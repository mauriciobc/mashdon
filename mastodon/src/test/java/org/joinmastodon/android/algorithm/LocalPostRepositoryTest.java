package org.joinmastodon.android.algorithm;

import org.junit.Test;

import me.grishka.appkit.api.Callback;
import org.joinmastodon.android.algorithm.CacheWindowResult; // Adjust package path as needed

public class LocalPostRepositoryTest {

    @Test
    public void getRecentPostsWithMetadata_nullCallback_doesNotThrow() {
        LocalPostRepository repo = new LocalPostRepository();
        repo.getRecentPostsWithMetadata("fake-account", 24, (Callback<CacheWindowResult>) null);
    }
}
