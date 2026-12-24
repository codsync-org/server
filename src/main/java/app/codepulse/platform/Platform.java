package app.codepulse.platform;

import java.util.Locale;

public enum Platform {
    LEETCODE("LeetCode", "https://leetcode.com/u/%s/"),
    CODEFORCES("Codeforces", "https://codeforces.com/profile/%s"),
    CODECHEF("CodeChef", "https://www.codechef.com/users/%s"),
    GEEKSFORGEEKS("GeeksforGeeks", "https://www.geeksforgeeks.org/user/%s/"),
    HACKERRANK("HackerRank", "https://www.hackerrank.com/profile/%s"),
    ATCODER("AtCoder", "https://atcoder.jp/users/%s");

    public final String label;
    private final String profileUrl;

    Platform(String label, String profileUrl) {
        this.label = label;
        this.profileUrl = profileUrl;
    }

    public String profileUrl(String handle) { return profileUrl.formatted(handle); }

    public static Platform parse(String s) {
        try {
            return Platform.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown platform: " + s);
        }
    }
}
