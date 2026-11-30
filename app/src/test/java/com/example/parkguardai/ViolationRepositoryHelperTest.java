package com.example.parkguardai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.example.parkguardai.data.model.GuardDraft;
import com.example.parkguardai.data.repository.ViolationRepository;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ViolationRepositoryHelperTest {

    @Test
    public void testExtractTargetPlates_splitsAndNormalizesBatchPlates() {
        GuardDraft draft = new GuardDraft();
        draft.isBatch = true;
        draft.plate = "69-D1 363.77, 68-K4 5584";
        draft.batchPlates = Arrays.asList("69-D1 363.77", "68-K4 5584");

        List<String> result = ViolationRepository.extractTargetPlates(draft);
        assertEquals(Arrays.asList("69D136377", "68K45584"), result);
        for (String plate : result) {
            assertTrue(plate.matches("^[0-9A-Z]{5,12}$"));
        }
    }

    @Test
    public void testExtractTargetPlates_deduplicatesAndFallsBack() {
        GuardDraft dupDraft = new GuardDraft();
        dupDraft.plate = "69-D1 363.77, 69D136377\n68-K4 5584";
        assertEquals(Arrays.asList("69D136377", "68K45584"),
                ViolationRepository.extractTargetPlates(dupDraft));

        GuardDraft singleDraft = new GuardDraft();
        singleDraft.plate = "69D136377";
        assertEquals(Collections.singletonList("69D136377"),
                ViolationRepository.extractTargetPlates(singleDraft));

        GuardDraft emptyDraft = new GuardDraft();
        emptyDraft.plate = "";
        assertEquals(Collections.singletonList(""),
                ViolationRepository.extractTargetPlates(emptyDraft));
    }

    @Test
    public void testPerVehiclePenalty_dividesEvenlyOrPreservesZero() {
        assertEquals("100.000 đ",
                ViolationRepository.perVehiclePenalty("200.000 đ", 2));
        assertEquals("0 đ (Nhắc nhở)",
                ViolationRepository.perVehiclePenalty("0 đ (Nhắc nhở)", 2));
        assertEquals("150.000 đ",
                ViolationRepository.perVehiclePenalty("150.000 đ", 1));
    }
}
