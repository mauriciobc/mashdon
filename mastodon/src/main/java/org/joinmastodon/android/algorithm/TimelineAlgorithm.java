package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.List;

public interface TimelineAlgorithm {
    List<Status> sort(List<Status> statuses);
}
