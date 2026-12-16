package com.monindo.protocol.ethip.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.monindo.protocol.ethip.kb.Requirement;
import java.time.Duration;
import org.junit.jupiter.api.Test;
class ClientLimitsTest {

    @Test
    @Requirement("SEC-RES-001")
    void defaultsAreTheApprovedBounds() {
        assertThat(ClientLimits.defaults()).isEqualTo(
                new ClientLimits(1, 64, Duration.ofSeconds(3), 1_048_576, 10_000, 1_000, 1_024));
    }

    @Test
    @Requirement("SEC-RES-001")
    void everyBoundMustBePositive() {
        Duration t = Duration.ofSeconds(1);
        for (int i = 0; i < 6; i++) {
            int[] v = {1, 1, 1, 1, 1, 1};
            v[i] = 0;
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ClientLimits(v[0], v[1], t, v[2], v[3], v[4], v[5]));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new ClientLimits(1, 1, Duration.ZERO, 1, 1, 1, 1));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ClientLimits(1, 1, Duration.ofMillis(-1), 1, 1, 1, 1));
        assertThatNullPointerException().isThrownBy(() -> new ClientLimits(1, 1, null, 1, 1, 1, 1));
    }
}
