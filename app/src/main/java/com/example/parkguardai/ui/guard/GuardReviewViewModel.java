package com.example.parkguardai.ui.guard;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.parkguardai.data.datasource.FirestoreAccessGrantDataSource;
import com.example.parkguardai.data.model.GuardDraft;
import com.example.parkguardai.data.repository.ViolationRepository;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;

import java.io.IOException;
import java.util.List;

/** Điều phối quyền, upload ảnh Cloudinary và lưu hồ sơ Firestore thật cho màn rà soát. */
public final class GuardReviewViewModel extends AndroidViewModel {
    public static final class SubmitState {
        public final boolean loading;
        public final boolean success;
        public final boolean error;
        @Nullable public final String errorMessage;
        public final ViolationRepository.Stage stage;
        public final String recordId;

        SubmitState(boolean loading, boolean success, boolean error,
                    ViolationRepository.Stage stage, String recordId) {
            this(loading, success, error, null, stage, recordId);
        }

        SubmitState(boolean loading, boolean success, boolean error,
                    @Nullable String errorMessage,
                    ViolationRepository.Stage stage, String recordId) {
            this.loading = loading;
            this.success = success;
            this.error = error;
            this.errorMessage = errorMessage;
            this.stage = stage;
            this.recordId = recordId;
        }
    }

    private final FirestoreAccessGrantDataSource grants =
            new FirestoreAccessGrantDataSource(FirebaseFirestore.getInstance());
    private final ViolationRepository repository;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MutableLiveData<List<String>> scopes = new MutableLiveData<>();
    private final MutableLiveData<SubmitState> submit = new MutableLiveData<>(
            new SubmitState(false, false, false, null, null));

    public GuardReviewViewModel(@NonNull Application application) {
        super(application);
        repository = new ViolationRepository(application);
    }

    public LiveData<List<String>> getScopes() { return scopes; }
    public LiveData<SubmitState> getSubmit() { return submit; }

    public void consumeSuccess() {
        submit.setValue(new SubmitState(false, false, false, null, null));
    }

    public void loadScopes() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            scopes.setValue(null);
            return;
        }
        grants.getSnapshotFromServer(user.getUid())
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful() && task.getResult().access
                            == FirestoreAccessGrantDataSource.Access.GUARD) {
                        scopes.setValue(task.getResult().scopes);
                    } else {
                        scopes.setValue(null);
                    }
                });
    }

    public void submit(GuardDraft draft) {
        SubmitState current = submit.getValue();
        if (current != null && current.loading) return;

        submit.setValue(new SubmitState(true, false, false,
                ViolationRepository.Stage.CHECKING_ACCESS, null));
        repository.submit(draft, stage -> main.post(() -> {
                    SubmitState active = submit.getValue();
                    if (active != null && active.loading
                            && stage != ViolationRepository.Stage.COMPLETE) {
                        submit.setValue(new SubmitState(true, false, false, stage, null));
                    }
                }))
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful()) {
                        submit.setValue(new SubmitState(false, true, false,
                                ViolationRepository.Stage.COMPLETE, task.getResult()));
                    } else {
                        submit.setValue(new SubmitState(false, false, true,
                                formatSubmitError(task.getException()), null, null));
                    }
                });
    }

    @Nullable
    private static String formatSubmitError(@Nullable Exception e) {
        if (e == null) return null;
        if (e instanceof FirebaseFirestoreException) {
            FirebaseFirestoreException ffe = (FirebaseFirestoreException) e;
            if (ffe.getCode() == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                return "Máy chủ từ chối lưu hồ sơ (kiểm tra quyền khu vực, biển số 5–12 ký tự hoặc chênh lệch GPS <= 5 giây). Bản nháp vẫn được giữ trên máy.";
            }
            if (ffe.getCode() == FirebaseFirestoreException.Code.UNAVAILABLE
                    || ffe.getCode() == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED) {
                return "Không kết nối được máy chủ. Bản nháp đã được giữ trên thiết bị để gửi lại sau.";
            }
        }
        if ((e instanceof SecurityException || e instanceof IllegalArgumentException)
                && e.getMessage() != null && !e.getMessage().trim().isEmpty()) {
            return e.getMessage().trim() + " Bản nháp vẫn được giữ trên thiết bị.";
        }
        if (e instanceof IOException) {
            return "Không tải được ảnh bằng chứng lên máy chủ. Kiểm tra mạng rồi thử lại; bản nháp vẫn còn trên thiết bị.";
        }
        return null;
    }
}
