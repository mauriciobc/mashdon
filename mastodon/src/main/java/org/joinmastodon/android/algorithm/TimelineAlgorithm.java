package org.joinmastodon.android.algorithm;

import androidx.annotation.NonNull;
import org.joinmastodon.android.model.Status;

import java.util.List;

/**
 * Algorithm for sorting timeline status items.
 */
public interface TimelineAlgorithm {
    /**
     * Sorts the provided list of statuses according to the algorithm's criteria.
     * Implementations should not modify the input list.
     *
     * @param statuses the list of statuses to sort
     * @return a new sorted list of statuses
     */
    @NonNull
    List<Status> sort(@NonNull List<Status> statuses);
}
