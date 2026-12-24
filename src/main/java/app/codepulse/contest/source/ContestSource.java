package app.codepulse.contest.source;

import app.codepulse.platform.Platform;

import java.util.List;

public interface ContestSource {
    Platform platform();

    /** Upcoming and running contests. */
    List<ContestInfo> upcoming();
}
