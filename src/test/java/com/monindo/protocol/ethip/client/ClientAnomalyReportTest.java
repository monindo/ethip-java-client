package com.monindo.protocol.ethip.client;

import static com.monindo.protocol.ethip.client.EthipClientTest.failure;
import static com.monindo.protocol.ethip.client.EthipClientTest.get;
import static com.monindo.protocol.ethip.client.EthipClientTest.limits;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.anomaly.AnomalyLog;
import com.monindo.protocol.ethip.anomaly.AnomalyReplay;
import com.monindo.protocol.ethip.anomaly.AnomalyReport;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The anomaly reports of the client: what a malformed reply logs, and only when the application asks. */
@Tag("SEC-ERR-002")
class ClientAnomalyReportTest {

    private static final ClassId IDENTITY = new ClassId(1);
    private static final InstanceId ONE = new InstanceId(1);
    private static final AttributeId VENDOR = new AttributeId(1);

    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    private FakeDevice device;
    private EthipClient client;
    private EthipTarget target;

    private void start(boolean reports) throws Exception {
        device = new FakeDevice();
        client = EthipClient.builder().originator(0xFFFF, 1).limits(limits(Duration.ofSeconds(1)))
                .anomalyReports(reports).diagnostics(events::add).build();
        client.connect();
        target = new EthipTarget(device.address(), Route.none());
    }

    @AfterEach
    void stop() throws Exception {
        client.close();
        device.close();
    }

    private CompletionStage<CipData> vendor() {
        return client.getAttribute(target, IDENTITY, ONE, VENDOR);
    }

    private String detail(DiagnosticEvent.Type type) {
        return events.stream().filter(e -> e.type() == type).findFirst().orElseThrow().detail();
    }

    @Test
    @Requirement("SEC-ERR-002")
    void reportsAreOffByDefault() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(false);
            device.omitReplyBit = true;
            assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class);
            assertThat(log.lines()).isEmpty();
            assertThat(detail(DiagnosticEvent.Type.SECURITY_MALFORMED)).doesNotContain("report");
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aReplyWithoutTheReplyBitGivesOneReportThatReplays() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(true);
            get(client.identify(target));
            device.omitReplyBit = true;
            assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class);
            AnomalyReport r = log.report(0);
            assertThat(r.role()).isEqualTo("client");
            assertThat(r.transport()).isEqualTo("tcp");
            assertThat(r.event().type()).isEqualTo("SECURITY_MALFORMED");
            assertThat(r.event().stage()).isEqualTo("cip");
            assertThat(r.event().service()).contains("get-attribute-single");
            assertThat(r.setting("acceptRepliesWithoutReplyBit")).isEqualTo(false);
            assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
            assertThat(AnomalyReplay.describe(AnomalyReplay.replay(r))).contains("stage cip");
            assertThat(detail(DiagnosticEvent.Type.SECURITY_MALFORMED)).endsWith("(report " + r.id() + ")");
            String line = log.line(0);
            assertThat(line).contains("https://github.com/monindo/ethip-java-client/issues/new")
                    .contains("\"vendorId\":65535").contains("\"productName\":\"fake\"")
                    .contains("\"address\":\"192.0.2.10:").doesNotContain("127.0.0.1");
            // The same anomaly again gives no second line within the hour.
            assertThat(failure(vendor())).isInstanceOf(MalformedMessageException.class);
            Thread.sleep(200);
            assertThat(log.lines()).hasSize(1);
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aTagValueThatDoesNotDecodeNamesItsReport() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(true);
            device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[] {1});
            Throwable f = failure(client.logix(target).readTag("Tag"));
            assertThat(f).isInstanceOf(MalformedMessageException.class);
            AnomalyReport r = log.report(0);
            assertThat(f.getMessage()).endsWith("(report " + r.id() + ")");
            assertThat(r.frameAtFault().layer()).isEqualTo("cip");
            assertThat(r.event().service()).contains("read-tag");
            assertThat(r.event().stage()).isEqualTo("service");
            assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aReplyToNoRequestIsATransactionAnomaly() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(true);
            get(vendor());
            device.tamper = m -> m.command() == Encapsulation.SEND_RR_DATA ? m.reply(m.session() ^ 1, 0, m.data())
                    : m;
            failure(vendor());
            AnomalyReport r = log.report(0);
            assertThat(r.event().type()).isEqualTo("SECURITY_UNMATCHED");
            assertThat(r.event().stage()).isEqualTo("transaction");
            assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Decoded.class);
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void anAnswerThatDecodesGivesNoReport() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(true);
            assertThat(get(vendor()).length()).isEqualTo(2);
            // A DINT of 5.
            device.objects = (r, p) -> FakeDevice.reply(r.service(), 0, new byte[] {(byte) 0xC4, 0, 5, 0, 0, 0});
            assertThat(get(client.logix(target).readTag("Tag"))).isNotNull();
            Thread.sleep(200);
            assertThat(log.lines()).isEmpty();
        }
    }
}
