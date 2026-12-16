package com.monindo.protocol.ethip.client.docs;

import com.monindo.protocol.ethip.docs.RequirementsCoverage;
import org.junit.jupiter.api.Test;

/** Traceability of ethip-client (see {@link RequirementsCoverage}). */
class RequirementsCoverageTest {

    @Test
    void traceabilityIsConsistentAndTheMatrixIsCurrent() throws Exception {
        RequirementsCoverage.check();
    }
}
