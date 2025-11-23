package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class EngagementTimelineAlgorithm implements TimelineAlgorithm {
    @Override
    public List<Status> sort(List<Status> statuses) {
        if (statuses == null) {
            return new ArrayList<>();
        }
        List<Status> sorted = new ArrayList<>(statuses);
        Collections.sort(sorted, new Comparator<Status>() {
            @Override
            public int compare(Status s1, Status s2) {
                long score1 = getScore(s1);
                long score2 = getScore(s2);
                return Long.compare(score2, score1); // Descending order
            }
        });
        return sorted;
    }

    private long getScore(Status status) {
        if (status == null) {
            return 0;
        }
        Status content = status.reblog != null ? status.reblog : status;
        return content.reblogsCount * 2 + content.favouritesCount + content.repliesCount;
    }
}
