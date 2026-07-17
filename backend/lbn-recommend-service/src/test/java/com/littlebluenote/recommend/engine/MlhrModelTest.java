package com.littlebluenote.recommend.engine;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MlhrModelTest {

    @Test
    void bundledModelHasValidWeightsUsersAndSignals() throws Exception {
        MlhrModel model = new MlhrModel();
        model.load();

        assertEquals(1.0, model.alpha + model.beta + model.gamma, 1.0e-6);
        assertTrue(model.semanticRatio >= 0 && model.semanticRatio <= 1);
        assertTrue(model.modulationLb >= 0);
        assertTrue(model.modulationSc >= 0);
        assertTrue(model.users().size() >= 250, "The bundled model should cover the seeded catalog");

        for (Integer userId : model.users()) {
            List<MlhrModel.Signal> all = new java.util.ArrayList<>();
            all.addAll(model.struct(userId));
            all.addAll(model.sem(userId));
            all.addAll(model.cross(userId));
            assertFalse(all.isEmpty(), "Every modeled user needs at least one recommendation signal");
            for (MlhrModel.Signal signal : all) {
                assertNotEquals(userId.intValue(), signal.id, "Self-neighbors must not enter affinity");
                assertTrue(model.hasUser(signal.id), "Signal target must exist in the model");
                assertTrue(Double.isFinite(signal.score) && signal.score >= 0, "Signal score must be finite and non-negative");
            }
        }
    }
}
