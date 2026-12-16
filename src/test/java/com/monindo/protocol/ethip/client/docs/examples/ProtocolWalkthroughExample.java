package com.monindo.protocol.ethip.client.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.AttributeId;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.FakeDevice;
import com.monindo.protocol.ethip.codec.Encapsulation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The bytes that docs/explanation/ethernet-ip-and-cip.md shows are the bytes on the wire. */
class ProtocolWalkthroughExample {

    private static String hex(String grouped) {
        return grouped.replace(" ", "");
    }

    @Test
    void theExchangeOfTheExplanationIsOnTheWire() throws Exception {
        List<String> replies = new ArrayList<>();
        try (ControllerDevice controller = new ControllerDevice(); EthipClient client = ControllerDevice.client()) {
            controller.device.objects = (request, path) -> FakeDevice.reply(request.service(), 0, FakeDevice.u16(1));
            controller.device.tamper = reply -> {
                replies.add(HexFormat.of().formatHex(reply.encode()));
                return reply;
            };
            ControllerDevice.get(client.getAttribute(controller.target(), new ClassId(1), new InstanceId(1),
                    new AttributeId(1)));

            List<String> requests = controller.device.received.stream().map(Encapsulation::encode)
                    .map(HexFormat.of()::formatHex).toList();
            assertThat(requests).containsExactly(
                    hex("65000400 00000000 00000000 0000000000000000 00000000 01000000"),
                    hex("6f001800 34120000 00000000 0100000000000000 00000000 00000000 0a00 0200 00000000"
                            + " b2000800 0e03 200124013001"));
            assertThat(replies.get(1)).isEqualTo(hex("6f001600 34120000 00000000 0100000000000000 00000000"
                    + " 00000000 0000 0200 00000000 b2000600 8e000000 0100"));
        }
    }
}
