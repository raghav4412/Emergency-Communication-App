package com.example.project;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * Types:
 *   CHAT — normal text message
 *   SOS  — emergency alert with GPS payload
 *   NICK — nickname announcement sent on connect
 * Every message carries a UUID (id) used for mesh deduplication:
 * if a device has already seen this id it silently drops the message,
 * preventing infinite relay loops in future multi-hop setups.
 */
public class ChatMessage {

    public static final String TYPE_CHAT = "CHAT";
    public static final String TYPE_SOS  = "SOS";
    public static final String TYPE_NICK = "NICK";

    public final String id;
    public final String type;
    public final String sender;
    public final String body;
    public final long   timestamp;

    /** Create a new outgoing message (auto-generates id and timestamp). */
    public ChatMessage(String type, String sender, String body) {
        this.id        = UUID.randomUUID().toString();
        this.type      = type;
        this.sender    = sender;
        this.body      = body;
        this.timestamp = System.currentTimeMillis();
    }

    /** Deserialisation constructor used by fromJson(). */
    private ChatMessage(String id, String type, String sender, String body, long timestamp) {
        this.id        = id;
        this.type      = type;
        this.sender    = sender;
        this.body      = body;
        this.timestamp = timestamp;
    }

    // ── Serialisation ─────────────────────────────────────────────────────────

    /** Serialise to a single-line JSON string ready for transmission. */
    public String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("id",        id);
            o.put("type",      type);
            o.put("sender",    sender);
            o.put("body",      body);
            o.put("timestamp", timestamp);
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** Parse JSON string back into a ChatMessage. Returns null on failure. */
    public static ChatMessage fromJson(String json) {
        try {
            JSONObject o = new JSONObject(json);
            return new ChatMessage(
                    o.getString("id"),
                    o.getString("type"),
                    o.getString("sender"),
                    o.getString("body"),
                    o.getLong("timestamp")
            );
        } catch (JSONException e) {
            return null;
        }
    }

    // ── Display helpers ───────────────────────────────────────────────────────

    /** HH:mm:ss string from the message timestamp. */
    public String getTimeString() {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                .format(new Date(timestamp));
    }

    /**
     * Returns the display string shown in the chat list.
     * SOS messages get a prominent prefix so they are impossible to miss.
     */
    public String toDisplayString() {
        if (TYPE_SOS.equals(type)) {
            return "🆘 SOS from " + sender + " [" + getTimeString() + "]\n" + body;
        }
        return "[" + getTimeString() + "] " + sender + ": " + body;
    }
}