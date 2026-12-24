package app.codepulse.platform.fetch;

import app.codepulse.platform.Platform;

public interface PlatformFetcher {
    Platform platform();

    /** Fetches the public profile. Throws FetchException.NotFound when the handle does not exist. */
    PlatformStats fetch(String handle);

    /**
     * The public, user-editable profile text (name, bio, organisation...) where a verification code can go.
     * Throws FetchException.NotFound when the handle does not exist.
     */
    String profileText(String handle);

    /** Where, in plain words, the user should paste the code on this platform. */
    String verifyWhere();
}
