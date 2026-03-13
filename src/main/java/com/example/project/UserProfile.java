package com.example.project;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Stores the user's display nickname in SharedPreferences so it
 * persists across sessions without needing any account or server.
 */
public class UserProfile {

    private static final String PREFS_NAME   = "meshguard_prefs";
    private static final String KEY_NICK     = "user_nickname";
    private static final String DEFAULT_NICK = "Unknown";

    private final SharedPreferences prefs;

    public UserProfile(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** Returns the stored nickname, or "Unknown" if none has been set yet. */
    public String getNickname() {
        return prefs.getString(KEY_NICK, DEFAULT_NICK);
    }

    /** Persists a new nickname. */
    public void setNickname(String nick) {
        prefs.edit().putString(KEY_NICK, nick.trim()).apply();
    }

    /** True if the user has explicitly saved a nickname. */
    public boolean hasNickname() {
        return !DEFAULT_NICK.equals(prefs.getString(KEY_NICK, DEFAULT_NICK));
    }
}