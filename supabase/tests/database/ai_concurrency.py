"""Exercise overlapping attempts on a local, migrated database using two psql sessions."""

import secrets
import subprocess
import sys
import threading
import uuid
from concurrent.futures import ThreadPoolExecutor

PSQL = sys.argv[1:] or ["psql"]
ACCOUNT = uuid.uuid4()
# The test owns a synthetic budget row. A collision fails the entire setup.
MONTH = f"{3000 + secrets.randbelow(5000)}-01-01"


def sql(query):
    result = subprocess.run(
        [*PSQL, "-X", "-qAt", "-v", "ON_ERROR_STOP=1"],
        input=query,
        capture_output=True,
        text=True,
        timeout=15,
    )
    if result.returncode:
        raise RuntimeError(f"psql failed with exit code {result.returncode}")
    return [line for line in result.stdout.splitlines() if line]


def action(name, request=None, attempt=None):
    request_id = f"'{request}'" if request else "null"
    attempt_id = f"'{attempt}'" if attempt else "null"
    return f"""
        select ai_private.delivery_event(
            '{ACCOUNT}', '{name}', 'test', 1, {request_id}, {attempt_id}, null,
            2, 20, 10, '{MONTH} 12:00:00Z'
        )->>'code';
    """


def race(name, pairs):
    gate = threading.Barrier(2, timeout=5)

    def worker(pair):
        gate.wait()
        rows = sql(f"""
            begin;
            set local statement_timeout = '6s';
            select pg_backend_pid(), extract(epoch from clock_timestamp());
            {action(name, *pair)}
            select pg_sleep(0.6);
            select extract(epoch from clock_timestamp());
            commit;
        """)
        pid, start = rows[0].split("|")
        return pid, float(start), float(rows[2]), rows[1]

    with ThreadPoolExecutor(max_workers=2) as pool:
        runs = list(pool.map(worker, pairs))
    if runs[0][0] == runs[1][0] or max(r[1] for r in runs) >= min(r[2] for r in runs):
        raise AssertionError("The two database transactions did not overlap")
    return [r[3] for r in runs]


def main():
    local = sql("select inet_server_addr() is null or inet_server_addr() in ('127.0.0.1', '::1');")
    if local != ["t"]:
        raise RuntimeError("Use a disposable local Supabase database")
    sql(f"""
        begin;
        insert into auth.users(id, email_confirmed_at) values ('{ACCOUNT}', now());
        insert into family_private.profiles(user_id, display_name) values ('{ACCOUNT}', '테스트');
        insert into ai_private.monthly_cost values ('{MONTH}', 0, 0, null);
        commit;
    """)
    try:
        if sql(action("consent")) != ["OK"]:
            raise AssertionError("Synthetic account could not consent")
        pairs = [(uuid.uuid4(), uuid.uuid4()) for _ in range(2)]
        started = race("start", pairs)
        if sorted(started) != ["IN_PROGRESS", "OK"]:
            raise AssertionError(started)
        winner = pairs[started.index("OK")]
        if sql(action("deliver", *winner)) != ["OK"]:
            raise AssertionError("Could not issue delivery receipt")
        pending = sql(f"""
            select count(*) from ai_private.requests where user_id = '{ACCOUNT}' and state = 'succeeded';
        """)
        if pending != ["0"]:
            raise AssertionError("Charged before ACK")
        finished = race("ack", [winner, winner])
        if finished != ["OK", "OK"]:
            raise AssertionError(finished)
        counts = sql(f"""
            select count(*) from ai_private.requests where user_id = '{ACCOUNT}' and state = 'succeeded';
            select attempts from ai_private.monthly_cost where month_kst = '{MONTH}';
        """)
        if counts != ["1", "1"]:
            raise AssertionError(counts)
    finally:
        sql(f"""
            begin;
            delete from auth.users where id = '{ACCOUNT}';
            delete from ai_private.monthly_cost where month_kst = '{MONTH}';
            commit;
        """)
    print("Two overlapping starts, two overlapping ACKs, one dispatch and one successful charge")


if __name__ == "__main__":
    main()
