package app.codsync.contest.source;

import app.codsync.platform.Platform;

import java.util.List;

public interface ContestSource {
    Platform platform();

    /** Upcoming and running contests. */
    List<ContestInfo> upcoming();
}
