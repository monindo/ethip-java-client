package com.monindo.protocol.ethip.client.docs;

import com.monindo.protocol.ethip.docs.ModuleChecks;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
/** The JPMS boundary of ethip-client. */
class ModuleDescriptorTest {

    @Test
    void onlyTheApiIsExported() throws IOException {
        var d = ModuleChecks.descriptor("com.monindo.protocol.ethip.client");
        assertThat(ModuleChecks.exports(d)).isEqualTo(Map.of("com.monindo.protocol.ethip.client", Set.of(),
                "com.monindo.protocol.ethip.client.logix", Set.of(),
                "com.monindo.protocol.ethip.client.pccc", Set.of()));
        ModuleChecks.closedAndPackagesComplete(d, Set.of("java.base", "com.monindo.protocol.ethip.common"));
    }
}
