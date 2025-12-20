package org.joinmastodon.android.api;

import org.junit.Test;

public class MastodonAPIControllerTest {
    @Test
    public void testInitialization() {
        try {
            Class.forName("org.joinmastodon.android.api.MastodonAPIController");
        } catch (ClassNotFoundException e) {
            e.printStackTrace();
        }
    }
}
