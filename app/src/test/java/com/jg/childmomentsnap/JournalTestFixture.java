package com.jg.childmomentsnap;

import android.content.Context;
import androidx.activity.ComponentActivity;
import androidx.lifecycle.SavedStateHandleSupport;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.viewmodel.CreationExtras;
import com.jg.childmomentsnap.core.data.cloud.FamilyRemote;
import com.jg.childmomentsnap.core.data.cloud.MomentsCloud;
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings;
import com.jg.childmomentsnap.core.data.cloud.Session;
import com.jg.childmomentsnap.core.data.cloud.SessionVault;
import com.jg.childmomentsnap.core.data.journal.AccountDeletionQueue;
import com.jg.childmomentsnap.core.data.journal.DraftService;
import com.jg.childmomentsnap.core.data.journal.JournalLocal;
import com.jg.childmomentsnap.core.data.journal.JournalService;
import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore;
import com.jg.childmomentsnap.core.data.photo.ShareableJpeg;
import com.jg.childmomentsnap.database.room.DiaryDatabase;
import com.jg.childmomentsnap.feature.home.journal.JournalViewModel;
import okhttp3.OkHttpClient;

/** 첫 화면을 그리기 전에 로그인 정보와 HTTP 응답만 시험용으로 교체한다. */
final class JournalTestFixture {
    static void install(ComponentActivity host, DiaryDatabase database, OkHttpClient http, boolean readOnly) {
        Context context = host.getApplicationContext();
        ServiceSettings settings = new ServiceSettings("https://draft.invalid", "sb_publishable_test", false);
        SessionVault vault = new SessionVault() {
            private volatile Session session = new Session("adult", "test", "test", Long.MAX_VALUE, readOnly);

            @Override public Session read() { return session; }
            @Override public void store(Session next) { session = next; }
        };
        MomentsCloud cloud = new MomentsCloud(settings, vault, http);
        ShareableJpeg jpeg = new ShareableJpeg(context);
        JournalService journal = new JournalService(
            new JournalLocal(database, new DiaryPhotoStore(context, database)),
            new FamilyRemote(cloud, jpeg), new AccountDeletionQueue(context, settings)
        );
        DraftService drafts = new DraftService(context, cloud, jpeg);
        ViewModelProvider.Factory factory = new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type, CreationExtras extras) {
                return type.cast(new JournalViewModel(
                    journal, drafts, SavedStateHandleSupport.createSavedStateHandle(extras), context
                ));
            }
        };
        new ViewModelProvider(host, factory).get(JournalViewModel.class);
    }
}
