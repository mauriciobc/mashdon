package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Status;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FeedEngineFilterTest {

    @Test
    public void testHasMatchingHashtag() {
        Status status = new Status();
        status.tags = new ArrayList<>();
        Hashtag tag1 = new Hashtag();
        tag1.name = "java";
        status.tags.add(tag1);

        // Test Include
        List<String> includes = Arrays.asList("java");
        assertTrue("Should match included tag", FeedChefUtils.hasMatchingHashtag(status, includes));

        List<String> includes2 = Arrays.asList("kotlin");
        assertFalse("Should not match missing tag", FeedChefUtils.hasMatchingHashtag(status, includes2));
    }

    @Test
    public void testHasExcludedHashtag() {
        Status status = new Status();
        status.tags = new ArrayList<>();
        Hashtag tag1 = new Hashtag();
        tag1.name = "spoiler";
        status.tags.add(tag1);

        List<String> excludes = Arrays.asList("spoiler");
        assertTrue("Should match excluded tag", FeedChefUtils.hasMatchingHashtag(status, excludes));

        List<String> excludes2 = Arrays.asList("safe");
        assertFalse("Should not match non-excluded tag", FeedChefUtils.hasMatchingHashtag(status, excludes2));
    }
}
