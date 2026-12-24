package app.codepulse.contest.source;

import app.codepulse.platform.Platform;

import java.time.Instant;

public record ContestInfo(Platform platform, String externalId, String name, String url, Instant startAt, Instant endAt) {}
