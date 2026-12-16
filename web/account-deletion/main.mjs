import { config } from "./config.mjs";
import { DeletionFlow, RequestFailure, supportLink } from "./service.mjs";

const flow = new DeletionFlow(config, location.origin);
const steps = document.getElementById("steps");
const notice = document.getElementById("notice");
const messages = {
  credentials: "이메일과 비밀번호를 확인해 주세요. 가입할 때 받은 이메일 인증도 마쳐야 해요.",
  rate_limit: "로그인 요청이 많아요. 잠시 후 다시 시도해 주세요.",
  invalid_state: "계정과 가족 정보를 확인할 수 없어 요청을 중단했어요. 다시 로그인해 주세요.",
  access_denied: "서버에서 이 계정 정보를 열 수 없어요. 삭제 요청을 보낸 적이 있다면 ‘삭제 요청 접수 문의’에서 개발자에게 접수 여부를 확인해 주세요.",
  scope_changed: "가족 정보가 바뀌어 삭제하지 않았어요. 다시 로그인해 현재 범위를 확인해 주세요.",
  unavailable: "서버에 연결할 수 없어요. 인터넷 연결을 확인한 뒤 다시 시도해 주세요.",
};
let page = 0;

function show(template, focus = true) {
  notice.hidden = true;
  notice.textContent = "";
  steps.removeAttribute("aria-busy");
  steps.replaceChildren(document.getElementById(template).content.cloneNode(true));
  if (focus) steps.querySelector("h2").focus();
}

function busy(button, text) {
  steps.setAttribute("aria-busy", "true");
  for (const control of steps.querySelectorAll("button,input")) control.disabled = true;
  button.textContent = text;
}

function cancel() {
  page++;
  flow.cancel();
  login();
}

function failed(error) {
  flow.cancel();
  const code = error instanceof RequestFailure ? error.message : "";
  if (code === "uncertain") {
    show("uncertain");
    steps.querySelector("#check-again").addEventListener("click", () => login());
    return;
  }
  login();
  notice.hidden = false;
  notice.textContent = Object.hasOwn(messages, code) ? messages[code] : messages.unavailable;
  notice.focus();
}

function login(focus) {
  show("login", focus);
  const form = steps.querySelector("form");
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (steps.hasAttribute("aria-busy")) return;
    const current = page;
    const request = flow.signIn(form.querySelector("#email").value, form.querySelector("#password").value);
    form.reset();
    busy(form.querySelector("button"), "계정 확인 중…");
    try {
      const overview = await request;
      if (current === page) review(overview);
    } catch (error) {
      if (current === page) failed(error);
    }
  });
}

function explain(overview) {
  const { role, account, diaries, members, children, joining } = overview;
  const labels = { admin: "관리자", guardian: "보호자", viewer: "읽기 전용" };
  steps.querySelector(".identity").textContent = account + " · " + (labels[role] ?? "연결된 가족 없음");
  const impact = steps.querySelector(".impact");
  if (role === "admin") {
    impact.textContent = `나를 포함해 가족 ${members}명이 함께 쓰는 공간을 닫아요. 아이 ${children}명의 공유 일기 ${diaries}편과 사진이 모두 사라져요. 다른 가족의 계정은 남아요.`;
  } else if (role) {
    impact.textContent = "가족 공간에서 나가고 내가 공유한 글과 사진을 지워요. 다른 가족이 공유한 글은 남아요.";
  } else {
    impact.textContent = joining
      ? "가입 승인 대기 중인 가족 초대도 취소해요. 가족의 일기와 사진에는 영향이 없어요."
      : "이 계정과 연결된 가족 공간이 없어요. 다른 사람의 일기와 사진에는 영향이 없어요.";
  }
  steps.querySelector(".cancel").addEventListener("click", cancel);
}

function review(overview) {
  show("review");
  explain(overview);
  const admin = overview.role === "admin";
  const account = steps.querySelector("#account-check");
  const close = steps.querySelector("#close-check");
  const next = steps.querySelector("#next");
  if (admin) {
    steps.querySelector("#close-wrap").hidden = false;
    const transfer = steps.querySelector(".transfer");
    transfer.hidden = false;
    transfer.textContent = overview.transferring
      ? "가족 공간을 지키려면 여기서 취소하고 다른 보호자가 관리자 역할을 수락한 뒤 다시 요청해 주세요."
      : "가족 공간을 남기려면 먼저 앱의 ‘가족 구성원’에서 다른 보호자에게 관리자 역할을 제안해 주세요. 상대가 수락한 뒤 계정을 삭제하면 돼요.";
  }
  const validate = () => { next.disabled = !account.checked || (admin && !close.checked); };
  account.addEventListener("change", validate);
  close.addEventListener("change", validate);
  next.addEventListener("click", () => {
    if (next.disabled) return;
    flow.review({ account: account.checked, closeFamily: admin && close.checked });
    confirmRequest(overview);
  });
}

function confirmRequest(overview) {
  show("confirm");
  explain(overview);
  const submit = steps.querySelector("#submit");
  if (overview.role === "admin") {
    steps.querySelector("h2").textContent = "가족 공간을 닫고 내 계정도 삭제할까요?";
    submit.textContent = "가족 공간 종료 및 계정 삭제 요청";
  }
  steps.querySelector("#back").addEventListener("click", () => {
    flow.back();
    review(overview);
  });
  submit.addEventListener("click", async () => {
    if (submit.disabled) return;
    const current = page;
    busy(submit, "마지막 확인 중…");
    try {
      await flow.submit();
      if (current === page) show("received");
    } catch (error) {
      if (current === page) failed(error);
    }
  });
}

// Never show an embedded login form or use a query string, hash or browser
// storage to choose a destination, supply a token or skip a confirmation.
const support = supportLink(config.supportUrl, location.origin);
if (window.top === window && support) {
  const link = document.getElementById("contact-link");
  link.href = support;
  link.hidden = false;
  document.getElementById("contact-guide").hidden = true;
}
if (window.top === window && flow.configured) {
  document.getElementById("local").hidden = !flow.local;
  window.addEventListener("pagehide", () => {
    page++;
    flow.cancel();
    steps.replaceChildren();
    notice.hidden = true;
    notice.textContent = "";
  });
  window.addEventListener("pageshow", (event) => {
    if (event.persisted) login(false);
  });
  login(false);
}
