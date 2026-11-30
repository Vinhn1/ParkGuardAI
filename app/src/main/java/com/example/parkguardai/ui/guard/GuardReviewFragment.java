package com.example.parkguardai.ui.guard;

import android.app.Activity;
import android.app.Dialog;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.example.parkguardai.R;
import com.example.parkguardai.ai.detection.PlateDetector;
import com.example.parkguardai.ai.ocr.PlateParser;
import com.example.parkguardai.ai.ocr.PlateTextReader;
import com.example.parkguardai.data.datasource.GuardImageProcessor;
import com.example.parkguardai.data.model.GuardDraft;
import com.example.parkguardai.data.repository.GuardDraftStore;
import com.example.parkguardai.data.repository.ViolationRepository;
import com.example.parkguardai.databinding.FragmentGuardReviewBinding;
import com.example.parkguardai.databinding.BottomSheetViolationTypeBinding;
import com.example.parkguardai.databinding.DialogLeaveDraftBinding;
import com.example.parkguardai.databinding.DialogUploadProgressBinding;
import com.example.parkguardai.databinding.DialogSaveSuccessBinding;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Hai bước rà soát ảnh/thông tin rồi xác nhận gửi hồ sơ; AI chỉ gợi ý vùng và chữ biển số. */
public final class GuardReviewFragment extends Fragment {
    private static final List<String> TYPE_CODES = Arrays.asList(
            "PARKING_WRONG_AREA", "BLOCKING_ENTRANCE", "NO_PARKING_ZONE", "OTHER");
    private FragmentGuardReviewBinding binding;
    private GuardReviewViewModel viewModel;
    private GuardDraftStore store;
    private GuardDraft draft;
    private Bitmap preview;
    private List<String> scopes;
    private boolean cropping;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Chỉ được tạo, dùng và đóng trên luồng {@link #io}. */
    private PlateDetector detector;
    private PlateTextReader textReader;
    /** Biển số AI đã điền gần nhất; dùng để không ghi đè giá trị bảo vệ tự nhập. */
    private String aiPlate = "";
    /** Tăng trên luồng chính để bỏ kết quả AI cũ. */
    private int aiVersion;
    private int selectedTypeIndex = -1;
    private Dialog uploadProgressDialog;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle state) {
        binding = FragmentGuardReviewBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        store = new GuardDraftStore(requireContext());
        textReader = new PlateTextReader();
        viewModel = new ViewModelProvider(this).get(GuardReviewViewModel.class);
        binding.backButton.setOnClickListener(v -> handleBack());
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(),
                new OnBackPressedCallback(true) {
                    @Override public void handleOnBackPressed() { handleBack(); }
                });
        String id = getArguments() == null ? null : getArguments().getString("draftId");
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        String uid = currentUser != null ? currentUser.getUid() : "";
        try { draft = store.load(id, uid); }
        catch (IOException | IllegalArgumentException failure) {
            binding.locationText.setText(R.string.guard_review_missing);
            binding.continueButton.setEnabled(false);
            return;
        }
        binding.backEditButton.setOnClickListener(v -> showEdit());
        binding.cropButton.setOnClickListener(v -> crop());
        binding.continueButton.setOnClickListener(v -> review());
        binding.submitButton.setOnClickListener(v -> viewModel.submit(draft));
        selectedTypeIndex = state == null ? TYPE_CODES.indexOf(draft.typeCode)
                : state.getInt("selectedTypeIndex", TYPE_CODES.indexOf(draft.typeCode));
        updateSelectedType();
        binding.typeSelectButton.setOnClickListener(v -> showTypeSheet());
        binding.plateInput.setText(draft.plate);
        if (draft.isBatch) {
            int count = draft.batchPlates != null ? draft.batchPlates.size() : 2;
            showPlateHint("Hồ sơ vi phạm hàng loạt (" + count + " xe) cùng hiện trường & thời điểm.");
        }
        binding.noteInput.setText(draft.note);
        if (draft.penaltyAmount != null && !draft.penaltyAmount.isEmpty()) {
            binding.penaltyInput.setText(draft.penaltyAmount);
        } else {
            int vehicleCount = (draft.batchPlates != null && !draft.batchPlates.isEmpty()) ? draft.batchPlates.size() : 1;
            int total = 100000 * vehicleCount;
            binding.penaltyInput.setText(String.format(Locale.US, "%,d đ", total).replace(',', '.'));
        }

        binding.chipPenalty100.setOnClickListener(v -> binding.penaltyInput.setText("100.000 đ"));
        binding.chipPenalty150.setOnClickListener(v -> binding.penaltyInput.setText("150.000 đ"));
        binding.chipPenalty200.setOnClickListener(v -> binding.penaltyInput.setText("200.000 đ"));
        binding.chipPenalty300.setOnClickListener(v -> binding.penaltyInput.setText("300.000 đ"));
        binding.chipPenaltyZero.setOnClickListener(v -> binding.penaltyInput.setText("0 đ (Nhắc nhở)"));

        binding.timeText.setText(getString(R.string.guard_review_time,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT,
                        new Locale("vi", "VN")).format(new Date(draft.capturedAtMillis))));
        binding.locationText.setText(getString(R.string.guard_review_location,
                draft.latitude, draft.longitude, draft.accuracyMeters));
        binding.cropButton.setEnabled(draft.originalUpload == null && draft.cropUpload == null);
        loadImages();
        viewModel.getScopes().observe(getViewLifecycleOwner(), values -> {
            scopes = values;
            if (values == null || values.isEmpty()) {
                binding.continueButton.setEnabled(false);
                binding.locationText.setText(R.string.guard_review_no_scope);
                return;
            }
            binding.scopeSpinner.setAdapter(new ArrayAdapter<>(requireContext(),
                    android.R.layout.simple_spinner_dropdown_item, values));
            int selectedScope = values.indexOf(draft.scopeId);
            if (selectedScope >= 0) binding.scopeSpinner.setSelection(selectedScope);
            binding.continueButton.setEnabled(draft.locationAccepted && !cropping);
        });
        viewModel.getSubmit().observe(getViewLifecycleOwner(), this::renderSubmit);
        viewModel.loadScopes();
    }

    private void loadImages() {
        Activity activity = requireActivity();
        io.execute(() -> {
            try {
                File originalFile = store.imageFile(draft.id, false);
                if (!originalFile.exists()) {
                    throw new IOException("Primary photo file not found");
                }
                Bitmap loaded = new GuardImageProcessor().loadPreview(originalFile);
                File cropFile = draft.cropName.isEmpty() ? null : store.imageFile(draft.id, true);
                Bitmap crop = (cropFile != null && cropFile.exists())
                        ? BitmapFactory.decodeFile(cropFile.getAbsolutePath()) : null;
                activity.runOnUiThread(() -> {
                    if (binding == null) return;
                    preview = loaded;
                    binding.originalImage.setImageBitmap(loaded);
                    binding.confirmImage.setImageBitmap(loaded);
                    if (crop != null) {
                        binding.cropPreview.setImageBitmap(crop);
                        binding.cropPreview.setVisibility(View.VISIBLE);
                        binding.cropButton.setText(R.string.guard_review_recrop);
                    }
                    binding.cropButton.setEnabled(draft.originalUpload == null && draft.cropUpload == null);

                    if (draft.plateBoxes != null && !draft.plateBoxes.isEmpty()) {
                        List<RectF> pixelBoxes = new ArrayList<>();
                        for (float[] norm : draft.plateBoxes) {
                            pixelBoxes.add(GuardImageProcessor.fromNormalizedBox(
                                    norm, loaded.getWidth(), loaded.getHeight()));
                        }
                        showSelections(pixelBoxes, loaded);
                        if (crop != null) {
                            showAutoCropSuccessHint(pixelBoxes.size());
                        }
                    }

                    boolean needsAutoCrop = crop == null
                            || draft.plateBoxes == null || draft.plateBoxes.isEmpty();
                    if (draft.plate.isEmpty() || needsAutoCrop) {
                        autoDetectAndCropPlates(loaded);
                    }
                });
            } catch (IOException failure) {
                activity.runOnUiThread(() -> {
                    if (binding != null) {
                        binding.cropButton.setEnabled(false);
                        binding.continueButton.setEnabled(false);
                        binding.locationText.setText(R.string.guard_review_missing);
                    }
                });
            }
        });
    }

    private void showAutoCropSuccessHint(int boxCount) {
        if (binding == null || draft == null) return;
        if (draft.isBatch) {
            int vehicleCount = (draft.batchPlates != null && !draft.batchPlates.isEmpty())
                    ? draft.batchPlates.size() : boxCount;
            showPlateHint(getString(R.string.guard_review_auto_cropped_multi, vehicleCount, boxCount));
        } else {
            showPlateHint(getString(R.string.guard_review_auto_cropped_single));
        }
    }

    private void crop() {
        if (preview == null || draft.originalUpload != null || draft.cropUpload != null) return;
        RectF selection = binding.cropSelection.getNormalizedSelection();
        float frameW = binding.imageFrame.getWidth();
        float frameH = binding.imageFrame.getHeight();
        float scale = Math.min(frameW / preview.getWidth(), frameH / preview.getHeight());
        float left = (frameW - preview.getWidth() * scale) / 2f;
        float top = (frameH - preview.getHeight() * scale) / 2f;
        RectF imageRect = new RectF(
                (selection.left * frameW - left) / (preview.getWidth() * scale),
                (selection.top * frameH - top) / (preview.getHeight() * scale),
                (selection.right * frameW - left) / (preview.getWidth() * scale),
                (selection.bottom * frameH - top) / (preview.getHeight() * scale));
        binding.cropButton.setEnabled(false);
        cropping = true;
        binding.continueButton.setEnabled(false);
        Activity activity = requireActivity();
        io.execute(() -> {
            try {
                File output = store.imageFile(draft.id, true);
                new GuardImageProcessor().saveCrop(preview, imageRect, output);
                draft.cropName = output.getName();
                List<float[]> manualBox = new ArrayList<>(1);
                manualBox.add(new float[]{
                        clamp01(imageRect.left),
                        clamp01(imageRect.top),
                        clamp01(imageRect.right),
                        clamp01(imageRect.bottom)
                });
                draft.plateBoxes = manualBox;
                store.save(draft);
                Bitmap crop = BitmapFactory.decodeFile(output.getAbsolutePath());
                activity.runOnUiThread(() -> {
                    if (binding == null) return;
                    if (crop != null) {
                        binding.cropPreview.setImageBitmap(crop);
                        binding.cropPreview.setVisibility(View.VISIBLE);
                    }
                    binding.cropButton.setText(R.string.guard_review_recrop);
                    showPlateHint(getString(R.string.guard_review_crop_done));
                    binding.cropButton.setEnabled(true);
                    cropping = false;
                    binding.continueButton.setEnabled(scopes != null && !scopes.isEmpty()
                            && draft.locationAccepted);
                    // Bảo vệ đã chỉnh khung: nếu là hồ sơ 1 xe, đọc lại chữ trên vùng mới.
                    if (!draft.isBatch) {
                        readPlate(crop, ++aiVersion);
                    }
                });
            } catch (IOException failure) {
                activity.runOnUiThread(() -> {
                    if (binding == null) return;
                    showPlateHint(getString(R.string.guard_review_crop_failed));
                    binding.cropButton.setEnabled(true);
                    cropping = false;
                    binding.continueButton.setEnabled(scopes != null && !scopes.isEmpty()
                            && draft.locationAccepted);
                });
            }
        });
    }

    /**
     * Tự động phát hiện 1 hoặc nhiều vùng biển số trên ảnh gốc, đặt khung chọn khớp vùng biển số
     * và tự động cắt + lưu ảnh xem trước mà không cần bảo vệ kéo khung thủ công.
     */
    private void autoDetectAndCropPlates(Bitmap image) {
        int version = ++aiVersion;
        if (binding != null && (draft.plate.isEmpty()
                || binding.cropPreview.getVisibility() != View.VISIBLE)) {
            showPlateHint(getString(R.string.guard_review_auto_cropping));
        }
        final String targetClean = currentPlateInput();
        final boolean isBatchDraft = draft != null && draft.isBatch;
        final boolean canModifyFiles = draft != null && draft.originalUpload == null && draft.cropUpload == null;
        Activity activity = requireActivity();
        Context appContext = requireContext().getApplicationContext();

        io.execute(() -> {
            List<RectF> pixelBoxes = new ArrayList<>();
            List<float[]> normBoxes = new ArrayList<>();
            Bitmap resultCrop = null;

            try {
                if (detector == null) detector = new PlateDetector(appContext);
                List<PlateDetector.Detection> found = detector.detect(image);

                if (isBatchDraft && !found.isEmpty()) {
                    List<Bitmap> cropBitmaps = new ArrayList<>();
                    for (PlateDetector.Detection d : found) {
                        RectF padded = GuardImageProcessor.expandBox(
                                d.box, image.getWidth(), image.getHeight(), 0.12f, 0.16f);
                        Bitmap cropBmp = GuardImageProcessor.cropBox(image, padded);
                        if (cropBmp != null) {
                            pixelBoxes.add(padded);
                            normBoxes.add(GuardImageProcessor.toNormalizedBox(
                                    padded, image.getWidth(), image.getHeight()));
                            cropBitmaps.add(cropBmp);
                        }
                    }
                    resultCrop = GuardImageProcessor.buildPlateStripBitmap(cropBitmaps);
                    for (Bitmap b : cropBitmaps) {
                        if (b != null && !b.isRecycled()) b.recycle();
                    }
                } else if (!found.isEmpty()) {
                    PlateDetector.Detection chosen = found.get(0);
                    if (found.size() > 1 && !targetClean.isEmpty() && textReader != null) {
                        for (PlateDetector.Detection d : found) {
                            RectF candidateRect = GuardImageProcessor.expandBox(
                                    d.box, image.getWidth(), image.getHeight(), 0.12f, 0.16f);
                            Bitmap candidateCrop = GuardImageProcessor.cropBox(image, candidateRect);
                            if (candidateCrop == null) continue;
                            Bitmap prepared = GuardImageProcessor.prepareForOcr(candidateCrop);
                            try {
                                com.google.mlkit.vision.text.Text txt = Tasks.await(textReader.read(prepared));
                                PlateParser.Result parsed = PlateParser.parse(txt);
                                if (parsed != null) {
                                    String clean = parsed.formattedPlate.toUpperCase(Locale.ROOT)
                                            .replaceAll("[\\s.\\-]", "");
                                    if (targetClean.equals(clean)) {
                                        chosen = d;
                                        break;
                                    }
                                }
                            } catch (Exception ignored) {
                            } finally {
                                if (prepared != candidateCrop && !prepared.isRecycled()) prepared.recycle();
                                if (!candidateCrop.isRecycled()) candidateCrop.recycle();
                            }
                        }
                    }

                    RectF padded = GuardImageProcessor.expandBox(
                            chosen.box, image.getWidth(), image.getHeight(), 0.12f, 0.16f);
                    Bitmap cropBmp = GuardImageProcessor.cropBox(image, padded);
                    if (cropBmp != null) {
                        pixelBoxes.add(padded);
                        normBoxes.add(GuardImageProcessor.toNormalizedBox(
                                padded, image.getWidth(), image.getHeight()));
                        resultCrop = cropBmp;
                    }
                }

                if (resultCrop != null && !pixelBoxes.isEmpty() && canModifyFiles) {
                    File output = store.imageFile(draft.id, true);
                    GuardImageProcessor.saveBitmapJpeg(resultCrop, output, 94);
                    draft.cropName = output.getName();
                    draft.plateBoxes = new ArrayList<>(normBoxes);
                    store.save(draft);
                }
            } catch (Exception ignored) {
                // TFLite có thể bỏ sót góc chụp, tiếp tục fallback sang OCR toàn ảnh
            }

            final Bitmap finalResultCrop = resultCrop;
            activity.runOnUiThread(() -> {
                if (binding == null || version != aiVersion) return;
                if (!pixelBoxes.isEmpty() && finalResultCrop != null) {
                    if (canModifyFiles) {
                        showSelections(pixelBoxes, image);
                    }
                    binding.cropPreview.setImageBitmap(finalResultCrop);
                    binding.cropPreview.setVisibility(View.VISIBLE);
                    binding.cropButton.setText(R.string.guard_review_recrop);
                    if (currentPlateInput().isEmpty()) {
                        readPlate(finalResultCrop, version);
                    } else {
                        showAutoCropSuccessHint(normBoxes.size());
                    }
                } else {
                    readPlateFromFullImage(image, version);
                }
            });
        });
    }

    private void readPlateFromFullImage(Bitmap image, int version) {
        if (binding == null || textReader == null) return;
        if (currentPlateInput().isEmpty()) {
            showPlateHint(getString(R.string.guard_review_ai_detecting));
        }
        final String targetClean = currentPlateInput();
        final boolean isBatchDraft = draft != null && draft.isBatch;
        final boolean canModifyFiles = draft != null && draft.originalUpload == null && draft.cropUpload == null;

        try {
            textReader.read(image).addOnCompleteListener(task -> {
                if (binding == null || version != aiVersion) return;
                if (!task.isSuccessful() || task.getResult() == null) {
                    if (currentPlateInput().isEmpty()) {
                        showPlateHint(getString(R.string.guard_review_ai_no_box));
                    }
                    return;
                }
                List<PlateParser.Result> parsedList = PlateParser.parseAll(task.getResult());
                if (parsedList.isEmpty()) {
                    if (currentPlateInput().isEmpty()) {
                        showPlateHint(getString(R.string.guard_review_ai_no_box));
                    }
                    return;
                }

                String current = currentPlateInput();
                if (current.isEmpty() || current.equals(aiPlate)) {
                    String suggested;
                    if (isBatchDraft && parsedList.size() > 1) {
                        List<String> plateStrings = new ArrayList<>();
                        for (PlateParser.Result res : parsedList) {
                            plateStrings.add(res.formattedPlate);
                        }
                        suggested = android.text.TextUtils.join(", ", plateStrings);
                    } else {
                        suggested = parsedList.get(0).formattedPlate;
                    }
                    aiPlate = suggested;
                    binding.plateInput.setText(suggested);
                    showPlateHint(getString(R.string.guard_review_ai_suggestion, suggested));
                }

                if (!canModifyFiles) return;

                List<PlateParser.Result> boxCandidates = new ArrayList<>();
                if (isBatchDraft) {
                    for (PlateParser.Result res : parsedList) {
                        if (res.boundingBox != null) boxCandidates.add(res);
                    }
                } else {
                    PlateParser.Result matched = null;
                    for (PlateParser.Result res : parsedList) {
                        if (res.boundingBox == null) continue;
                        if (matched == null) matched = res;
                        String clean = res.formattedPlate.toUpperCase(Locale.ROOT)
                                .replaceAll("[\\s.\\-]", "");
                        if (!targetClean.isEmpty() && targetClean.equals(clean)) {
                            matched = res;
                            break;
                        }
                    }
                    if (matched != null) boxCandidates.add(matched);
                }

                if (boxCandidates.isEmpty()) return;

                io.execute(() -> {
                    List<RectF> pixelBoxes = new ArrayList<>();
                    List<float[]> normBoxes = new ArrayList<>();
                    List<Bitmap> cropBitmaps = new ArrayList<>();
                    try {
                        for (PlateParser.Result res : boxCandidates) {
                            RectF padded = GuardImageProcessor.expandBox(
                                    new RectF(res.boundingBox), image.getWidth(), image.getHeight(),
                                    0.15f, 0.20f);
                            Bitmap cropBmp = GuardImageProcessor.cropBox(image, padded);
                            if (cropBmp != null) {
                                pixelBoxes.add(padded);
                                normBoxes.add(GuardImageProcessor.toNormalizedBox(
                                        padded, image.getWidth(), image.getHeight()));
                                cropBitmaps.add(cropBmp);
                            }
                        }
                        Bitmap strip = GuardImageProcessor.buildPlateStripBitmap(cropBitmaps);
                        for (Bitmap b : cropBitmaps) {
                            if (b != null && !b.isRecycled()) b.recycle();
                        }
                        if (strip == null || pixelBoxes.isEmpty()) return;

                        File output = store.imageFile(draft.id, true);
                        GuardImageProcessor.saveBitmapJpeg(strip, output, 94);
                        draft.cropName = output.getName();
                        draft.plateBoxes = new ArrayList<>(normBoxes);
                        store.save(draft);

                        Activity act = getActivity();
                        if (act == null) return;
                        act.runOnUiThread(() -> {
                            if (binding == null || version != aiVersion) return;
                            showSelections(pixelBoxes, image);
                            binding.cropPreview.setImageBitmap(strip);
                            binding.cropPreview.setVisibility(View.VISIBLE);
                            binding.cropButton.setText(R.string.guard_review_recrop);
                            if (!targetClean.isEmpty()) {
                                showAutoCropSuccessHint(normBoxes.size());
                            }
                        });
                    } catch (Exception ignored) { }
                });
            });
        } catch (RuntimeException e) {
            if (currentPlateInput().isEmpty()) {
                showPlateHint(getString(R.string.guard_review_ai_error));
            }
        }
    }

    /** Chuyển danh sách hộp pixel ảnh sang tọa độ chuẩn hóa của khung (ảnh hiển thị fitCenter). */
    private void showSelections(List<RectF> boxes, Bitmap image) {
        if (boxes == null || boxes.isEmpty() || binding == null) return;
        binding.imageFrame.post(() -> {
            if (binding == null) return;
            float frameW = binding.imageFrame.getWidth();
            float frameH = binding.imageFrame.getHeight();
            if (frameW <= 0 || frameH <= 0) return;
            float scale = Math.min(frameW / image.getWidth(), frameH / image.getHeight());
            float left = (frameW - image.getWidth() * scale) / 2f;
            float top = (frameH - image.getHeight() * scale) / 2f;
            List<RectF> frameBoxes = new ArrayList<>(boxes.size());
            for (RectF box : boxes) {
                frameBoxes.add(new RectF(
                        (left + box.left * scale) / frameW,
                        (top + box.top * scale) / frameH,
                        (left + box.right * scale) / frameW,
                        (top + box.bottom * scale) / frameH));
            }
            binding.cropSelection.setDetectedBoxes(frameBoxes);
        });
    }

    private void showSelection(RectF box, Bitmap image) {
        showSelections(Collections.singletonList(box), image);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private void readPlate(@Nullable Bitmap crop, int version) {
        if (binding == null || textReader == null) return;
        if (crop == null) {
            showPlateHint(getString(R.string.guard_review_ai_ocr_empty));
            return;
        }
        showPlateHint(getString(R.string.guard_review_ai_reading));
        try {
            textReader.read(crop).addOnCompleteListener(task -> {
                if (binding == null || version != aiVersion) return;
                if (!task.isSuccessful() || task.getResult() == null) {
                    showPlateHint(getString(R.string.guard_review_ai_error));
                    return;
                }
                PlateParser.Result parsed = PlateParser.parse(task.getResult());
                if (parsed == null) {
                    showPlateHint(getString(R.string.guard_review_ai_ocr_empty));
                    return;
                }
                String current = currentPlateInput();
                if (current.isEmpty() || current.equals(aiPlate)) {
                    aiPlate = parsed.formattedPlate;
                    binding.plateInput.setText(parsed.formattedPlate);
                    showPlateHint(getString(R.string.guard_review_ai_suggestion, parsed.formattedPlate));
                } else {
                    showPlateHint(getString(R.string.guard_review_ai_kept_manual, parsed.formattedPlate));
                }
            });
        } catch (RuntimeException failure) {
            showPlateHint(getString(R.string.guard_review_ai_error));
        }
    }

    private String currentPlateInput() {
        return binding.plateInput.getText() == null ? ""
                : binding.plateInput.getText().toString().toUpperCase(Locale.ROOT)
                        .replaceAll("[\\s.\\-]", "");
    }

    private void showPlateHint(String message) {
        binding.plateSuggestionHint.setText(message);
        binding.plateSuggestionHint.setVisibility(View.VISIBLE);
    }

    private void showTypeSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        BottomSheetViolationTypeBinding sheet = BottomSheetViolationTypeBinding.inflate(
                getLayoutInflater());
        dialog.setContentView(sheet.getRoot());
        sheet.wrongAreaButton.setOnClickListener(v -> selectType(0, dialog));
        sheet.blockingButton.setOnClickListener(v -> selectType(1, dialog));
        sheet.noParkingButton.setOnClickListener(v -> selectType(2, dialog));
        sheet.otherButton.setOnClickListener(v -> selectType(3, dialog));
        dialog.show();
    }

    private void selectType(int index, BottomSheetDialog dialog) {
        selectedTypeIndex = index;
        updateSelectedType();
        binding.typeErrorText.setVisibility(View.GONE);

        int vehicleCount = (draft != null && draft.batchPlates != null && !draft.batchPlates.isEmpty())
                ? draft.batchPlates.size() : 1;
        int baseFine = 100000;
        if (index == 1) baseFine = 200000;
        else if (index == 2) baseFine = 150000;
        else if (index == 3) baseFine = 100000;

        int totalFine = baseFine * vehicleCount;
        String formattedFine = String.format(Locale.US, "%,d đ", totalFine).replace(',', '.');
        binding.penaltyInput.setText(formattedFine);

        dialog.dismiss();
    }

    private void updateSelectedType() {
        binding.typeSelectButton.setText(selectedTypeIndex < 0
                ? R.string.guard_review_type_unselected : typeLabelRes(selectedTypeIndex));
    }

    private void handleBack() {
        if (binding.confirmPanel.getVisibility() == View.VISIBLE) {
            showEdit();
        } else if (draft != null) {
            showLeaveDialog();
        } else {
            NavHostFragment.findNavController(this).navigateUp();
        }
    }

    private void showLeaveDialog() {
        DialogLeaveDraftBinding content = DialogLeaveDraftBinding.inflate(getLayoutInflater());
        Dialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setView(content.getRoot()).create();
        content.continueButton.setOnClickListener(v -> dialog.dismiss());
        content.saveButton.setOnClickListener(v -> {
            draft.plate = currentPlateInput();
            draft.note = binding.noteInput.getText() == null ? ""
                    : binding.noteInput.getText().toString().trim();
            draft.penaltyAmount = binding.penaltyInput.getText() == null ? "100.000 đ"
                    : binding.penaltyInput.getText().toString().trim();
            if (selectedTypeIndex >= 0) draft.typeCode = TYPE_CODES.get(selectedTypeIndex);
            int selectedScope = binding.scopeSpinner.getSelectedItemPosition();
            if (scopes != null && selectedScope >= 0 && selectedScope < scopes.size()) {
                draft.scopeId = scopes.get(selectedScope);
            }
            try {
                store.save(draft);
                dialog.dismiss();
                NavHostFragment.findNavController(this).navigateUp();
            } catch (IOException failure) {
                Snackbar.make(binding.getRoot(), R.string.guard_review_error,
                        Snackbar.LENGTH_LONG).show();
            }
        });
        content.discardButton.setOnClickListener(v -> {
            try {
                if (store.delete(draft.id, draft.ownerUid)) {
                    dialog.dismiss();
                    NavHostFragment.findNavController(this).navigateUp();
                } else {
                    Snackbar.make(binding.getRoot(), R.string.guard_draft_delete_failed,
                            Snackbar.LENGTH_LONG).show();
                }
            } catch (IOException failure) {
                Snackbar.make(binding.getRoot(), R.string.guard_draft_delete_failed,
                        Snackbar.LENGTH_LONG).show();
            }
        });
        dialog.show();
    }

    @StringRes
    private int typeLabelRes(int index) {
        if (index == 0) return R.string.guard_type_wrong_area;
        if (index == 1) return R.string.guard_type_blocking;
        if (index == 2) return R.string.guard_type_no_parking;
        return R.string.guard_type_other;
    }

    private void review() {
        if (draft == null || scopes == null || scopes.isEmpty() || !draft.locationAccepted) return;
        String rawPlate = binding.plateInput.getText() == null ? ""
                : binding.plateInput.getText().toString().toUpperCase(Locale.ROOT);
        String note = binding.noteInput.getText() == null ? ""
                : binding.noteInput.getText().toString().trim();
        binding.plateField.setError(null);
        binding.typeErrorText.setVisibility(View.GONE);

        boolean isBatchInput = (draft != null && draft.isBatch) || rawPlate.contains(",");
        String plateToSave;
        List<String> updatedBatch = new ArrayList<>();

        if (isBatchInput) {
            String[] parts = rawPlate.split(",");
            boolean anyInvalid = false;
            for (String p : parts) {
                String clean = p.replaceAll("[\\s.\\-]", "");
                if (!clean.isEmpty()) {
                    if (!clean.matches("[A-Z0-9]{5,12}")) {
                        anyInvalid = true;
                        break;
                    }
                    updatedBatch.add(p.trim());
                }
            }
            if (anyInvalid || (rawPlate.trim().isEmpty() && note.length() < 5)) {
                binding.plateField.setError(getString(R.string.guard_review_plate_error));
                return;
            }
            plateToSave = rawPlate.trim();
        } else {
            String singleClean = rawPlate.replaceAll("[\\s.\\-]", "");
            if ((!singleClean.isEmpty() && !singleClean.matches("[A-Z0-9]{5,12}"))
                    || (singleClean.isEmpty() && note.length() < 5)) {
                binding.plateField.setError(getString(R.string.guard_review_plate_error));
                return;
            }
            plateToSave = singleClean;
        }

        binding.noteField.setError(null);
        if (selectedTypeIndex < 0) {
            binding.typeErrorText.setVisibility(View.VISIBLE);
            return;
        }
        if (selectedTypeIndex == 3 && note.isEmpty()) {
            binding.noteField.setError(getString(R.string.guard_type_other_note_required));
            return;
        }
        String penaltyText = binding.penaltyInput.getText() == null ? "100.000 đ"
                : binding.penaltyInput.getText().toString().trim();
        if (penaltyText.isEmpty()) penaltyText = "100.000 đ";
        draft.penaltyAmount = penaltyText;
        draft.plate = plateToSave;
        draft.batchPlates = updatedBatch;
        draft.isBatch = updatedBatch.size() > 1;
        draft.note = note;
        draft.typeCode = TYPE_CODES.get(selectedTypeIndex);
        int selectedScope = binding.scopeSpinner.getSelectedItemPosition();
        if (selectedScope < 0 || selectedScope >= scopes.size()) return;
        draft.scopeId = scopes.get(selectedScope);
        try { store.save(draft); }
        catch (IOException failure) {
            binding.locationText.setText(R.string.guard_review_error);
            return;
        }
        String plateDisplay = plateToSave.isEmpty()
                ? getString(R.string.guard_review_notice_unknown_plate)
                : (isBatchInput ? (plateToSave + " (" + (draft.batchPlates != null ? draft.batchPlates.size() : "đa") + " xe)") : plateToSave);

        String summary = getString(R.string.guard_review_notice_template,
                plateDisplay,
                getString(typeLabelRes(selectedTypeIndex)),
                binding.timeText.getText().toString(),
                getString(R.string.guard_review_location,
                        draft.latitude, draft.longitude, draft.accuracyMeters),
                draft.scopeId,
                note.isEmpty() ? getString(R.string.guard_review_notice_no_note) : note);
        binding.confirmSummary.setText(summary);

        // Cập nhật giao diện xác nhận hiện đại, làm nổi bật biển số và chi tiết vi phạm
        List<String> detectedPlates = new ArrayList<>();
        if (draft.batchPlates != null && !draft.batchPlates.isEmpty()) {
            detectedPlates.addAll(draft.batchPlates);
        } else if (plateToSave.contains(",") || plateToSave.contains("\n") || plateToSave.contains("•")) {
            for (String p : plateToSave.replace("•", "").split("[,\\n]+")) {
                String clean = p.trim();
                if (!clean.isEmpty()) detectedPlates.add(clean);
            }
        } else if (!plateToSave.trim().isEmpty()) {
            detectedPlates.add(plateToSave.trim());
        }

        if (detectedPlates.size() > 1) {
            binding.tvConfirmVehicleCountBadge.setText(detectedPlates.size() + " xe phát hiện");
            populateConfirmBatchPlates(detectedPlates.toArray(new String[0]));
            binding.tvConfirmViolationType.setText(getString(typeLabelRes(selectedTypeIndex)) + " (Hàng loạt " + detectedPlates.size() + " xe)");
        } else {
            binding.tvConfirmVehicleCountBadge.setText("1 xe");
            for (int i = binding.layoutConfirmPlatesList.getChildCount() - 1; i >= 0; i--) {
                View child = binding.layoutConfirmPlatesList.getChildAt(i);
                if (child.getId() != R.id.tvConfirmPlateDisplay) {
                    binding.layoutConfirmPlatesList.removeViewAt(i);
                }
            }
            binding.tvConfirmPlateDisplay.setVisibility(View.VISIBLE);
            binding.tvConfirmPlateDisplay.setText(detectedPlates.isEmpty() ? "CHƯA XÁC ĐỊNH" : detectedPlates.get(0));
            binding.tvConfirmViolationType.setText(getString(typeLabelRes(selectedTypeIndex)));
        }

        binding.tvConfirmTime.setText(binding.timeText.getText().toString().replace("Chụp lúc: ", ""));
        binding.tvConfirmScope.setText(draft.scopeId);
        binding.tvConfirmLocation.setText(String.format(Locale.US, "%.5f, %.5f (sai số %.0f m)",
                draft.latitude, draft.longitude, draft.accuracyMeters));
        binding.tvConfirmNote.setText(note.isEmpty() ? "Không có ghi chú bổ sung" : note);
        binding.tvConfirmPenalty.setText(penaltyText);

        binding.editPanel.setVisibility(View.GONE);
        binding.confirmPanel.setVisibility(View.VISIBLE);
        animatePanel(binding.confirmPanel);
    }

    private void populateConfirmBatchPlates(String[] parts) {
        if (binding == null) return;
        for (int i = binding.layoutConfirmPlatesList.getChildCount() - 1; i >= 0; i--) {
            View child = binding.layoutConfirmPlatesList.getChildAt(i);
            if (child.getId() != R.id.tvConfirmPlateDisplay) {
                binding.layoutConfirmPlatesList.removeViewAt(i);
            }
        }
        binding.tvConfirmPlateDisplay.setVisibility(View.GONE);

        int dp8 = Math.round(8 * getResources().getDisplayMetrics().density);
        int dp10 = Math.round(10 * getResources().getDisplayMetrics().density);
        int dp12 = Math.round(12 * getResources().getDisplayMetrics().density);

        for (int i = 0; i < parts.length; i++) {
            android.widget.LinearLayout row = new android.widget.LinearLayout(requireContext());
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_button_dark_card);
            row.setPadding(dp12, dp10, dp12, dp10);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp8;
            row.setLayoutParams(lp);

            android.widget.TextView tvNum = new android.widget.TextView(requireContext());
            tvNum.setText(String.format(Locale.US, "#%02d", i + 1));
            tvNum.setTextColor(ContextCompat.getColor(requireContext(), R.color.accent_cyan));
            tvNum.setTextSize(12f);
            tvNum.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(tvNum);

            android.widget.TextView tvPlate = new android.widget.TextView(requireContext());
            tvPlate.setText(parts[i]);
            tvPlate.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary));
            tvPlate.setTextSize(16f);
            tvPlate.setTypeface(null, android.graphics.Typeface.BOLD);
            tvPlate.setLetterSpacing(0.06f);
            android.widget.LinearLayout.LayoutParams plateLp = new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
            plateLp.leftMargin = dp12;
            tvPlate.setLayoutParams(plateLp);
            row.addView(tvPlate);

            android.widget.TextView tvBadge = new android.widget.TextView(requireContext());
            tvBadge.setText("Chưa đăng ký");
            tvBadge.setTextSize(11f);
            tvBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.accent_amber));
            tvBadge.setTypeface(null, android.graphics.Typeface.BOLD);
            tvBadge.setBackgroundResource(R.drawable.bg_badge_warning_amber);
            tvBadge.setPadding(Math.round(8 * getResources().getDisplayMetrics().density),
                    Math.round(3 * getResources().getDisplayMetrics().density),
                    Math.round(8 * getResources().getDisplayMetrics().density),
                    Math.round(3 * getResources().getDisplayMetrics().density));
            row.addView(tvBadge);

            binding.layoutConfirmPlatesList.addView(row);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putInt("selectedTypeIndex", selectedTypeIndex);
        super.onSaveInstanceState(outState);
    }

    private void showEdit() {
        binding.confirmPanel.setVisibility(View.GONE);
        binding.editPanel.setVisibility(View.VISIBLE);
        animatePanel(binding.editPanel);
    }

    private void animatePanel(View panel) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        panel.animate().cancel();
        panel.setAlpha(0f);
        panel.setTranslationY(12f * getResources().getDisplayMetrics().density);
        panel.animate().alpha(1f).translationY(0f).setDuration(220L).start();
    }

    private void renderSubmit(GuardReviewViewModel.SubmitState state) {
        if (binding == null || draft == null) return;
        binding.submitProgress.setVisibility(state.loading ? View.VISIBLE : View.GONE);
        binding.submitButton.setEnabled(!state.loading && !state.success);
        binding.backEditButton.setEnabled(!state.loading);
        if (state.error) {
            if (state.errorMessage != null && !state.errorMessage.isEmpty()) {
                binding.submitStatus.setText(state.errorMessage);
            } else {
                binding.submitStatus.setText(R.string.guard_review_error);
            }
        } else {
            binding.submitStatus.setText(state.success ? R.string.guard_review_success
                    : state.stage == ViolationRepository.Stage.UPLOADING_ORIGINAL
                        ? R.string.guard_review_upload_original
                    : state.stage == ViolationRepository.Stage.UPLOADING_CROP
                        ? R.string.guard_review_upload_crop
                    : state.stage == ViolationRepository.Stage.SAVING_RECORD
                        ? R.string.guard_review_saving
                    : state.stage == ViolationRepository.Stage.CHECKING_ACCESS
                        ? R.string.guard_review_checking : R.string.guard_review_confirm_text);
        }

        // Hiển thị Dialog tiến trình (TASK-BACKEND-07)
        if (state.loading) {
            if (uploadProgressDialog == null) {
                DialogUploadProgressBinding progBinding = DialogUploadProgressBinding.inflate(getLayoutInflater());
                uploadProgressDialog = new MaterialAlertDialogBuilder(requireContext())
                        .setView(progBinding.getRoot())
                        .setCancelable(false)
                        .create();
                uploadProgressDialog.show();
            }
        } else {
            if (uploadProgressDialog != null) {
                uploadProgressDialog.dismiss();
                uploadProgressDialog = null;
            }
        }

        // Hiển thị Dialog thành công trước khi chuyển màn hình (TASK-BACKEND-07)
        if (state.success && state.recordId != null) {
            if (draft.isBatch && draft.batchPlates != null && draft.batchPlates.size() > 1) {
                Toast.makeText(requireContext(),
                        "Đã lưu thành công " + draft.batchPlates.size() + " hồ sơ vi phạm lên máy chủ.",
                        Toast.LENGTH_SHORT).show();
            }
            DialogSaveSuccessBinding successBinding = DialogSaveSuccessBinding.inflate(getLayoutInflater());
            Dialog successDialog = new MaterialAlertDialogBuilder(requireContext())
                    .setView(successBinding.getRoot())
                    .setCancelable(false)
                    .create();
            successDialog.show();

            binding.getRoot().postDelayed(() -> {
                if (successDialog.isShowing()) {
                    successDialog.dismiss();
                }
                if (binding == null) return;
                Bundle args = new Bundle();
                args.putString("recordId", state.recordId);
                viewModel.consumeSuccess();
                NavHostFragment.findNavController(this).navigate(R.id.action_review_to_detail, args);
            }, 1200L);
        }
    }

    @Override public void onDestroyView() {
        aiVersion++;
        if (textReader != null) textReader.close();
        textReader = null;
        binding = null;
        super.onDestroyView();
    }

    @Override public void onDestroy() {
        io.execute(() -> {
            if (detector != null) detector.close();
            detector = null;
        });
        io.shutdown();
        super.onDestroy();
    }
}
