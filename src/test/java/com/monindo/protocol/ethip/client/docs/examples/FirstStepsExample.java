package com.monindo.protocol.ethip.client.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;
import com.monindo.protocol.ethip.client.logix.LogixClient;
import java.io.IOException;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** The code of docs/tutorials/first-steps.md and of README.md. */
class FirstStepsExample {

    private final int vendorId = 0xFFFF;
    private final long serialNumber = 1;
    private EthipClient client;
    private EthipTarget target;
    private LogixClient logix;

    /** Step 2 and the README: these connect to a real address, so they compile only. */
    void createTheClient() {
        EthipClient client = EthipClient.builder()
                .anomalyReports(true)
                .originator(vendorId, serialNumber)
                .build();
        client.connect();
        EthipTarget target = EthipTarget.of("127.0.0.1");
    }

    void readme() {
        try (EthipClient client = EthipClient.builder()
                .originator(vendorId, serialNumber)
                .anomalyReports(true)
                .build()) {
            client.connect();
            LogixClient logix = client.logix(EthipTarget.logix("192.0.2.10", 0));
            TagValue value = logix.readTag("Counter").toCompletableFuture().join();
        }
    }

    private void askTheDevice() {
        DeviceIdentity identity = client.identify(target).toCompletableFuture().join();
        System.out.println(identity.productName() + " revision "
                + identity.revisionMajor() + "." + identity.revisionMinor());
    }

    private long readAnAttribute() {
        CipData vendor = client.getAttribute(target, new ClassId(1), new InstanceId(1), new AttributeId(1))
                .toCompletableFuture().join();
        System.out.println("vendor id " + vendor.unsigned(0, 2));
        return vendor.unsigned(0, 2);
    }

    private long readATag() {
        LogixClient logix = client.logix(target);
        TagValue counter = logix.readTag("Counter").toCompletableFuture().join();
        CipValue.Integral number = (CipValue.Integral) counter.elements().get(0);
        System.out.println("Counter = " + number.value() + " (" + number.type() + ")");
        return number.value();
    }

    private void writeATag() {
        logix.writeTag(new TagName("Counter"), TagValue.of(CipType.DINT, 43))
                .toCompletableFuture().join();
    }

    private void seeAFailure() {
        try {
            logix.readTag("NoSuchTag").toCompletableFuture().join();
        } catch (CompletionException e) {
            CipException refusal = (CipException) e.getCause();
            System.out.println("status 0x" + Integer.toHexString(refusal.status().general()));
        }
    }

    private void closeTheClient() {
        client.close();
    }

    @Test
    void theTutorialRuns() throws IOException {
        try (ControllerDevice controller = new ControllerDevice()) {
            client = ControllerDevice.client();
            target = controller.target();
            logix = client.logix(target);
            askTheDevice();
            assertThat(readAnAttribute()).isEqualTo(0xFFFF);
            assertThat(readATag()).isEqualTo(42);
            writeATag();
            seeAFailure();
            closeTheClient();
        }
    }
}
