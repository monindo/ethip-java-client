package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.anomaly.AnomalyFixtures;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Every anomaly fixture of this repository ({@code src/test/anomalies}) keeps the outcome that the protocol requires.
 * A fixture without an {@code expected} outcome fails and prints what the library does now.
 */
class AnomalyRegressionTest {

    @TestFactory
    Stream<DynamicTest> everyFixtureKeepsItsExpectedOutcome() {
        return AnomalyFixtures.tests();
    }
}
