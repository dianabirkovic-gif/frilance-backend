package com.frilanceos.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LoginThrottleTest {

    @Test
    void blocksAfterMaxFailuresCaseInsensitively() {
        LoginThrottle throttle = new LoginThrottle();
        for (int i = 0; i < LoginThrottle.MAX_FAILURES - 1; i++) {
            throttle.recordFailure("A@x.com");
        }
        assertThat(throttle.isBlocked("a@x.com")).isFalse();
        throttle.recordFailure(" a@X.com ");
        assertThat(throttle.isBlocked("a@x.com")).isTrue();
        assertThat(throttle.isBlocked("other@x.com")).isFalse();
    }

    @Test
    void successClearsCounter() {
        LoginThrottle throttle = new LoginThrottle();
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.recordFailure("a@x.com");
        }
        throttle.recordSuccess("a@x.com");
        assertThat(throttle.isBlocked("a@x.com")).isFalse();
    }
}
