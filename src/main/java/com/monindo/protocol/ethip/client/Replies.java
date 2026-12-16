package com.monindo.protocol.ethip.client;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipException;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.ServiceCode;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/** The Multiple Service Packet of every channel. */
final class Replies {

    private Replies() {
    }

    static CompletionStage<List<ServiceReply>> sendAll(MessageChannel channel, List<ServiceRequest> requests,
            Function<CipData, MessageRouter.Reply> parse) {
        CipData data = MultipleService.encode(requests.stream()
                .map(r -> MessageRouter.request(r.service().value(), r.path(), r.data())).toList());
        ServiceRequest packet = new ServiceRequest(new ServiceCode(MultipleService.SERVICE),
                CipPath.of(new ClassId(2), new InstanceId(1)), data);
        return channel.send(packet).thenApply(reply -> {
            // 0x1E, embedded service error, still carries the replies.
            if (!reply.status().isSuccess() && reply.status().general() != 0x1E) {
                throw new CipException(reply.status());
            }
            List<CipData> replies = MultipleService.decode(reply.data());
            if (replies.size() != requests.size()) {
                throw new MalformedMessageException("reply count differs");
            }
            return replies.stream().map(parse)
                    .map(r -> new ServiceReply(r.status(), r.data())).toList();
        });
    }
}
