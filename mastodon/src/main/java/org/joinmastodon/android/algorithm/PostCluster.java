package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class PostCluster {
    public final int id;
    public final List<Status> posts;
    public final Status centroid;
    public final double cohesion;

    public PostCluster(int id, List<Status> posts, Status centroid, double cohesion) {
        this.id = id;
        // Create defensive copy and wrap as unmodifiable to ensure true immutability
        this.posts = posts != null 
            ? Collections.unmodifiableList(new ArrayList<>(posts))
            : Collections.emptyList();
        this.centroid = centroid;
        this.cohesion = cohesion;
    }
}

