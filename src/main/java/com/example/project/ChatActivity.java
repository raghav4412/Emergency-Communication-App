package com.example.project;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChatActivity extends AppCompatActivity {

    private static final String TAG            = WiFiDirectActivity.TAG;
    private static final int    PORT           = 8888;
    private static final int    SOCKET_TIMEOUT = 10_000;
    private static final int    LOCATION_PERM  = 200;

    private static final String EXTRA_GROUP_OWNER_IP = "group_owner_ip";
    private static final String EXTRA_IS_GROUP_OWNER = "is_group_owner";

    // ── Dependencies ──────────────────────────────────────────────────────────
    private MessageCrypto crypto;
    private UserProfile   userProfile;
    private SosManager    sosManager;

    // ── UI ────────────────────────────────────────────────────────────────────
    private ListView         messageListView;
    private EditText         messageInput;
    private Button           sendButton;
    private Button           sosButton;
    private TextView         connectionStatus;
    private TextView         encryptionBadge;

    // ── State ─────────────────────────────────────────────────────────────────
    private final List<ChatMessage>  messages       = new ArrayList<>();
    private       MessageListAdapter messageAdapter;
    private       PrintWriter        outputStream;
    // FIX: removed pongReceived, PING_INTERVAL, PONG_TIMEOUT — heartbeat removed
    private final Set<String>        seenIds        = new HashSet<>();

    // ── Threading ─────────────────────────────────────────────────────────────
    // ALL UI updates must go through uiHandler — never touch views from a bg thread
    private final Handler         uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor  = Executors.newCachedThreadPool();

    // =========================================================================
    // Static factory
    // =========================================================================
    public static void start(Context context, String groupOwnerIp, boolean isGroupOwner) {
        Intent intent = new Intent(context, ChatActivity.class);
        intent.putExtra(EXTRA_GROUP_OWNER_IP, groupOwnerIp);
        intent.putExtra(EXTRA_IS_GROUP_OWNER, isGroupOwner);
        context.startActivity(intent);
    }

    // =========================================================================
    // Lifecycle
    // =========================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        // Init helpers
        crypto      = new MessageCrypto();
        userProfile = new UserProfile(this);
        sosManager  = new SosManager(this);

        // Bind views
        messageListView  = findViewById(R.id.message_list);
        messageInput     = findViewById(R.id.message_input);
        sendButton       = findViewById(R.id.btn_send);
        sosButton        = findViewById(R.id.btn_sos);
        connectionStatus = findViewById(R.id.connection_status);
        encryptionBadge  = findViewById(R.id.encryption_badge);

        // Setup list
        messageAdapter = new MessageListAdapter(this, messages);
        messageListView.setAdapter(messageAdapter);

        encryptionBadge.setText("🔒 AES-128 Encrypted");

        // Buttons disabled until socket connects
        sendButton.setEnabled(false);
        sosButton.setEnabled(false);

        sendButton.setOnClickListener(v -> sendChatMessage());
        sosButton.setOnClickListener(v -> triggerSos());

        // Show nickname dialog on first launch, then open socket
        if (!userProfile.hasNickname()) {
            promptNickname(this::startConnection);
        } else {
            startConnection();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        sosManager.cancel();
        executor.shutdownNow();
        uiHandler.removeCallbacksAndMessages(null);
    }

    // =========================================================================
    // Nickname prompt (first launch only)
    // =========================================================================
    private void promptNickname(Runnable onDone) {
        EditText input = new EditText(this);
        input.setHint("e.g. Riya, Rescue-1, DeviceA");
        input.setInputType(InputType.TYPE_CLASS_TEXT);

        new AlertDialog.Builder(this)
                .setTitle("Set Your Display Name")
                .setMessage("This name appears on all your messages and SOS alerts.")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("Save", (d, w) -> {
                    String nick = input.getText().toString().trim();
                    if (nick.isEmpty()) {
                        nick = "User-" + (int)(Math.random() * 9000 + 1000);
                    }
                    userProfile.setNickname(nick);
                    onDone.run();
                })
                .show();
    }

    // =========================================================================
    // Socket connection bootstrap
    // =========================================================================
    private void startConnection() {
        String  ip      = getIntent().getStringExtra(EXTRA_GROUP_OWNER_IP);
        boolean isOwner = getIntent().getBooleanExtra(EXTRA_IS_GROUP_OWNER, false);

        if (isOwner) {
            connectionStatus.setText("Role: Server — waiting for peer to connect…");
            startServer();
        } else {
            connectionStatus.setText("Role: Client — connecting to " + ip + "…");
            startClient(ip);
        }
    }

    // Server: open ServerSocket and wait for one client
    private void startServer() {
        executor.execute(() -> {
            ServerSocket ss = null;
            try {
                ss = new ServerSocket(PORT);
                Log.d(TAG, "Server listening on port " + PORT);
                Socket client = ss.accept(); // blocks until client connects
                ss.close();
                Log.d(TAG, "Client connected: " + client.getInetAddress());
                onSocketConnected(client);
            } catch (IOException e) {
                Log.e(TAG, "Server error: " + e.getMessage());
                // FIX: always use uiHandler when touching UI from background thread
                uiHandler.post(() ->
                        Toast.makeText(this,
                                "Server error: " + e.getMessage(), Toast.LENGTH_LONG).show()
                );
            } finally {
                if (ss != null && !ss.isClosed()) {
                    try { ss.close(); } catch (IOException ignored) {}
                }
            }
        });
    }

    // Client: connect to server IP
    private void startClient(String ip) {
        executor.execute(() -> {
            Socket socket = new Socket();
            try {
                socket.bind(null);
                socket.connect(new InetSocketAddress(ip, PORT), SOCKET_TIMEOUT);
                Log.d(TAG, "Connected to server: " + ip);
                onSocketConnected(socket);
            } catch (IOException e) {
                Log.e(TAG, "Client error: " + e.getMessage());
                // FIX: always use uiHandler when touching UI from background thread
                uiHandler.post(() ->
                        Toast.makeText(this,
                                "Connection error: " + e.getMessage(), Toast.LENGTH_LONG).show()
                );
            }
        });
    }

    // =========================================================================
    // Core socket I/O — called once connection is established
    // =========================================================================
    private void onSocketConnected(Socket socket) {
        try {
            outputStream = new PrintWriter(socket.getOutputStream(), true);
            BufferedReader reader =
                    new BufferedReader(new InputStreamReader(socket.getInputStream()));

            // FIX: UI updates MUST be on main thread — socket work is on bg thread
            uiHandler.post(() -> {
                connectionStatus.setText("Connected ✓  |  You: " + userProfile.getNickname());
                sendButton.setEnabled(true);
                sosButton.setEnabled(true);
                Toast.makeText(this, "Connected! You can now chat.", Toast.LENGTH_SHORT).show();
            });

            // Announce our nickname to peer
            sendRaw(new ChatMessage(ChatMessage.TYPE_NICK,
                    userProfile.getNickname(), userProfile.getNickname()));

            // Receive loop — runs on this background thread continuously
            String line;
            while ((line = reader.readLine()) != null) {
                handleIncoming(line); // processes on bg thread, posts UI work to uiHandler
            }

        } catch (IOException e) {
            Log.e(TAG, "Socket I/O error: " + e.getMessage());
            // FIX: UI update on main thread
            uiHandler.post(() -> {
                connectionStatus.setText("⚠ Connection lost.");
                sendButton.setEnabled(false);
                sosButton.setEnabled(false);
                appendSystemMsg("— Peer disconnected —");
            });
        }
    }

    // =========================================================================
    // Incoming message handler (runs on background thread)
    // =========================================================================
    private void handleIncoming(String raw) {
        // Step 1: decrypt
        String decrypted = crypto.decrypt(raw);

        // Step 2: parse JSON
        ChatMessage msg = ChatMessage.fromJson(decrypted);
        if (msg == null) {
            Log.w(TAG, "Could not parse incoming message, ignoring.");
            return;
        }

        // Step 3: deduplication — drop if we've seen this message ID before
        synchronized (seenIds) {
            if (seenIds.contains(msg.id)) return;
            seenIds.add(msg.id);
            if (seenIds.size() > 500) seenIds.clear();
        }

        // Step 4: dispatch by type
        // FIX: removed TYPE_PING and TYPE_PONG cases entirely — heartbeat was removed
        switch (msg.type) {

            case ChatMessage.TYPE_CHAT:
                // FIX: post to uiHandler — never call appendMessage from bg thread
                uiHandler.post(() -> appendMessage(msg));
                break;

            case ChatMessage.TYPE_SOS:
                // FIX: all UI work (appendMessage, dialog, vibrate) posted to main thread
                uiHandler.post(() -> {
                    appendMessage(msg);
                    vibrateAlert();
                    showSosDialog(msg);
                });
                break;

            case ChatMessage.TYPE_NICK:
                uiHandler.post(() ->
                        appendSystemMsg("→ " + msg.sender + " joined the chat")
                );
                break;

            default:
                Log.d(TAG, "Unknown message type: " + msg.type + " — ignored");
                break;
        }
    }

    // =========================================================================
    // Send a chat message
    // =========================================================================
    private void sendChatMessage() {
        String text = messageInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "Type a message first.", Toast.LENGTH_SHORT).show();
            return;
        }

        if (outputStream == null) {
            Toast.makeText(this, "Not connected yet. Wait for connection.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        ChatMessage msg = new ChatMessage(
                ChatMessage.TYPE_CHAT, userProfile.getNickname(), text);

        // Register our own message ID so we don't echo it back if relayed
        synchronized (seenIds) { seenIds.add(msg.id); }

        sendRaw(msg);

        // Show immediately in our own list
        appendMessage(msg);
        messageInput.setText("");
    }

    // Encrypt and write to socket on a background thread
    private void sendRaw(ChatMessage msg) {
        if (outputStream == null) return;
        String wire = crypto.encrypt(msg.toJson());
        // FIX: executor handles the blocking write — never block the main thread
        executor.execute(() -> {
            outputStream.println(wire);
            if (outputStream.checkError()) {
                Log.e(TAG, "PrintWriter error — connection may be lost.");
            }
        });
    }

    // =========================================================================
    // SOS Feature
    // =========================================================================
    private void triggerSos() {
        new AlertDialog.Builder(this)
                .setTitle("🆘 Send SOS Alert?")
                .setMessage("This will broadcast your GPS location to all connected peers as an emergency alert.")
                .setPositiveButton("SEND SOS", (d, w) -> {
                    sosButton.setEnabled(false);
                    sosButton.setText("Locating…");
                    fetchAndSendSos();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void fetchAndSendSos() {
        // Check location permission before calling SosManager
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, LOCATION_PERM);
            return;
        }

        sosManager.fetchLocationAndBuildSos(userProfile.getNickname(),
                new SosManager.SosCallback() {
                    @Override
                    public void onSosReady(String body) {
                        // FIX: SosManager already calls back on main thread
                        // so dispatchSos is safe to call directly here
                        dispatchSos(body);
                    }

                    @Override
                    public void onSosError(String reason) {
                        // Send SOS anyway without coordinates — never block emergency
                        String body = "⚠️ EMERGENCY ALERT ⚠️\n"
                                + "I need help!\n"
                                + "(Location unavailable: " + reason + ")";
                        dispatchSos(body);
                    }
                });
    }

    // FIX: dispatchSos is always called on main thread (from SosManager callback
    // which posts to mainHandler, or from onRequestPermissionsResult which is main thread)
    // So direct UI calls here are safe — no uiHandler.post() needed
    private void dispatchSos(String body) {
        ChatMessage sos = new ChatMessage(
                ChatMessage.TYPE_SOS, userProfile.getNickname(), body);

        synchronized (seenIds) { seenIds.add(sos.id); }

        // Send to peer
        sendRaw(sos);

        // Show in our own chat list immediately
        appendMessage(sos);

        // Vibrate on sender side too
        vibrateAlert();

        // Re-enable the button
        sosButton.setEnabled(true);
        sosButton.setText("🆘 SOS");

        Toast.makeText(this, "🆘 SOS alert sent!", Toast.LENGTH_LONG).show();
    }

    @Override
    public void onRequestPermissionsResult(int code,
                                           @NonNull String[] perms,
                                           @NonNull int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == LOCATION_PERM) {
            // Whether granted or denied, always send SOS
            // If denied, SosManager will fire onSosError with a reason
            fetchAndSendSos();
        }
    }

    // =========================================================================
    // UI helpers — must only be called from main thread
    // =========================================================================
    private void appendMessage(ChatMessage msg) {
        messages.add(msg);
        messageAdapter.notifyDataSetChanged();
        messageListView.smoothScrollToPosition(messages.size() - 1);
    }

    private void appendSystemMsg(String text) {
        appendMessage(new ChatMessage(ChatMessage.TYPE_CHAT, "System", text));
    }

    @SuppressWarnings("deprecation")
    private void vibrateAlert() {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null && v.hasVibrator()) {
            v.vibrate(new long[]{0, 400, 200, 400, 200, 400}, -1);
        }
    }

    private void showSosDialog(ChatMessage msg) {
        new AlertDialog.Builder(this)
                .setTitle("🆘 SOS ALERT RECEIVED!")
                .setMessage(msg.body)
                .setPositiveButton("OK", null)
                .show();
    }

    // =========================================================================
    // Custom adapter — SOS = red, System = grey, Chat = black
    // =========================================================================
    static class MessageListAdapter extends ArrayAdapter<ChatMessage> {

        MessageListAdapter(Context ctx, List<ChatMessage> list) {
            super(ctx, android.R.layout.simple_list_item_1, list);
        }

        @Override
        @NonNull
        public View getView(int pos, View convertView, @NonNull ViewGroup parent) {
            View view = super.getView(pos, convertView, parent);
            ChatMessage msg = getItem(pos);
            if (msg == null) return view;

            TextView tv = view.findViewById(android.R.id.text1);
            tv.setText(msg.toDisplayString());
            tv.setPadding(16, 10, 16, 10);

            if (ChatMessage.TYPE_SOS.equals(msg.type)) {
                tv.setTextColor(Color.RED);
                tv.setBackgroundColor(0xFFFFEEEE);
            } else if ("System".equals(msg.sender)) {
                tv.setTextColor(Color.GRAY);
                tv.setBackgroundColor(Color.WHITE);
            } else {
                tv.setTextColor(Color.BLACK);
                tv.setBackgroundColor(Color.WHITE);
            }
            return view;
        }
    }
}