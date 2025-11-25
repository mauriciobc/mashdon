package org.joinmastodon.android.algorithm;

import org.joinmastodon.android.model.Status;
import java.util.List;

public class PostCluster {
    public final int id;
    public final List<Status> posts;
    public final Status centroid;
    public final double cohesion;

    public PostCluster(int id, List<Status> posts, Status centroid, double cohesion) {
        this.id = id;
        this.posts = posts;
        this.centroid = centroid;
        this.cohesion = cohesion;
    }
}

