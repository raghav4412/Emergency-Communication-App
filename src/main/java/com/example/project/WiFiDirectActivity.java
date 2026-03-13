package com.example.project;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

public class WiFiDirectActivity extends AppCompatActivity
        implements WifiP2pManager.ConnectionInfoListener {

    public static final String TAG = "WiFiDirectChat";
    private static final int PERMISSIONS_REQUEST_CODE = 100;


    public static final boolean DEMO_MODE = true;

    private static final boolean DEMO_IS_SERVER = true;

    private static final String DEMO_SERVER_IP = "10.0.2.2";
    // ─────────────────────────────────────────────────────────────────────────

    WifiP2pManager manager;
    WifiP2pManager.Channel channel;

    private WiFiDirectBroadcastReceiver receiver;
    private boolean isWifiP2pEnabled = false;

    private final List<WifiP2pDevice> peers = new ArrayList<>();
    private ArrayAdapter<String> peersAdapter;
    private final List<String> peerNames = new ArrayList<>();

    private TextView statusText;
    private ListView peerListView;
    private Button discoverButton;
    private Button createGroupButton;

    private final Handler rediscoverHandler = new Handler(Looper.getMainLooper());
    private static final int REDISCOVER_INTERVAL_MS = 30_000;

    private final WifiP2pManager.PeerListListener peerListListener = peerList -> {
        List<WifiP2pDevice> refreshedPeers = new ArrayList<>(peerList.getDeviceList());
        peers.clear();
        peers.addAll(refreshedPeers);
        peerNames.clear();
        for (WifiP2pDevice device : peers) {
            String status = getDeviceStatus(device.status);
            peerNames.add(device.deviceName + "  [" + status + "]\n" + device.deviceAddress);
        }
        peersAdapter.notifyDataSetChanged();

        if (peers.isEmpty()) {
            statusText.setText("No peers found. Make sure both devices tap Discover.");
        } else {
            statusText.setText("Found " + peers.size() + " device(s). Tap one to connect.");
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_wifi_direct);

        statusText        = findViewById(R.id.status_text);
        peerListView      = findViewById(R.id.peer_list);
        discoverButton    = findViewById(R.id.btn_discover);
        createGroupButton = findViewById(R.id.btn_create_group);

        peersAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, peerNames);
        peerListView.setAdapter(peersAdapter);

        if (DEMO_MODE) {
            setupDemoMode();
            return; // skip real Wi-Fi Direct init
        }

        manager = (WifiP2pManager) getSystemService(WIFI_P2P_SERVICE);
        channel = manager.initialize(this, getMainLooper(), null);
        requestRequiredPermissions();

        discoverButton.setOnClickListener(v -> discoverPeers());
        createGroupButton.setOnClickListener(v -> createGroup());
        peerListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < peers.size()) connectToPeer(peers.get(position));
        });
    }

    // =========================================================================
    // DEMO MODE — simulates Wi-Fi Direct over localhost TCP for emulator testing
    // =========================================================================

    private void setupDemoMode() {
        statusText.setText("⚠ DEMO MODE (Emulator) — Wi-Fi Direct simulated over TCP");
        discoverButton.setEnabled(true);
        createGroupButton.setEnabled(true);

        // Show a clear explanation banner
        new AlertDialog.Builder(this)
                .setTitle("Running in Demo Mode")
                .setMessage(
                        "Wi-Fi Direct does not work on emulators.\n\n" +
                                "Demo mode simulates the connection over TCP so you can test " +
                                "all features including SOS.\n\n" +
                                "To test between two emulators:\n" +
                                "• Emulator 1: set DEMO_IS_SERVER = true, tap 'Create Group'\n" +
                                "• Emulator 2: set DEMO_IS_SERVER = false, tap 'Discover' then connect\n\n" +
                                "To test on a single emulator:\n" +
                                "• Just tap 'Create Group' — a loopback chat opens instantly."
                )
                .setPositiveButton("Got it", null)
                .show();

        discoverButton.setOnClickListener(v -> {
            statusText.setText("Demo: simulating peer discovery...");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                peerNames.clear();
                peerNames.add("Demo-Peer  [Available]\n" + DEMO_SERVER_IP);
                peersAdapter.notifyDataSetChanged();
                statusText.setText("Demo: found 1 simulated peer. Tap to connect.");
            }, 1500);
        });

        createGroupButton.setOnClickListener(v -> {
            statusText.setText("Demo: group created. Launching chat as SERVER...");
            new Handler(Looper.getMainLooper()).postDelayed(() ->
                    ChatActivity.start(this, "127.0.0.1", true), 800);
        });

        peerListView.setOnItemClickListener((parent, view, position, id) -> {
            statusText.setText("Demo: connecting to simulated peer...");
            new Handler(Looper.getMainLooper()).postDelayed(() ->
                    ChatActivity.start(this, DEMO_SERVER_IP, false), 800);
        });
    }

    // =========================================================================
    // REAL Wi-Fi Direct (physical devices only)
    // =========================================================================

    private void requestRequiredPermissions() {
        List<String> permissions = new ArrayList<>();
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        }
        List<String> toRequest = new ArrayList<>();
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(this, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(perm);
            }
        }
        if (!toRequest.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    toRequest.toArray(new String[0]), PERMISSIONS_REQUEST_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSIONS_REQUEST_CODE) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (!allGranted) {
                statusText.setText("⚠ Location permission denied. Discovery will not work.");
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (DEMO_MODE) return;
        receiver = new WiFiDirectBroadcastReceiver(manager, channel, this);
        registerReceiver(receiver, receiver.getIntentFilter());
        if (manager != null && channel != null) {
            manager.requestConnectionInfo(channel, this);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (DEMO_MODE) return;
        unregisterReceiver(receiver);
        stopAutoRediscover();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopAutoRediscover();
    }

    public void setIsWifiP2pEnabled(boolean enabled) {
        isWifiP2pEnabled = enabled;
        discoverButton.setEnabled(enabled);
        createGroupButton.setEnabled(enabled);
        statusText.setText(enabled
                ? "Wi-Fi Direct ON. Tap 'Discover Peers' on BOTH devices."
                : "Wi-Fi Direct OFF. Enable Wi-Fi on your device.");
        if (!enabled) stopAutoRediscover();
    }

    @SuppressLint("MissingPermission")
    private void discoverPeers() {
        if (!isWifiP2pEnabled) {
            Toast.makeText(this, "Please enable Wi-Fi on your device.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { startDiscovery(); }
            @Override public void onFailure(int r) { startDiscovery(); }
        });
    }

    @SuppressLint("MissingPermission")
    private void startDiscovery() {
        statusText.setText("Scanning... both devices must tap Discover at the same time.");
        manager.discoverPeers(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                statusText.setText("Scanning for peers...");
                scheduleAutoRediscover();
            }
            @Override
            public void onFailure(int reasonCode) {
                String reason = reasonCode == WifiP2pManager.BUSY
                        ? "System busy, retry in a moment."
                        : "Error code: " + reasonCode;
                statusText.setText("Discovery failed: " + reason);
                Log.e(TAG, "discoverPeers failed: " + reasonCode);
            }
        });
    }

    private void scheduleAutoRediscover() {
        stopAutoRediscover();
        rediscoverHandler.postDelayed(() -> {
            if (isWifiP2pEnabled && peers.isEmpty()) startDiscovery();
        }, REDISCOVER_INTERVAL_MS);
    }

    private void stopAutoRediscover() {
        rediscoverHandler.removeCallbacksAndMessages(null);
    }

    @SuppressLint("MissingPermission")
    private void connectToPeer(WifiP2pDevice device) {
        WifiP2pConfig config = new WifiP2pConfig();
        config.deviceAddress = device.deviceAddress;
        config.groupOwnerIntent = 0;
        statusText.setText("Connecting to " + device.deviceName + "...");
        manager.connect(channel, config, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                Toast.makeText(WiFiDirectActivity.this,
                        "Connection request sent.", Toast.LENGTH_SHORT).show();
            }
            @Override
            public void onFailure(int reason) {
                statusText.setText("Connection failed (code " + reason + "). Retry.");
                Log.e(TAG, "connect() failed: " + reason);
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void createGroup() {
        manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { doCreateGroup(); }
            @Override public void onFailure(int r) { doCreateGroup(); }
        });
    }

    @SuppressLint("MissingPermission")
    private void doCreateGroup() {
        manager.createGroup(channel, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                statusText.setText("Group Owner ready. Other device should tap Discover.");
            }
            @Override
            public void onFailure(int reason) {
                statusText.setText("Group creation failed (code " + reason + "). Retry.");
                Log.e(TAG, "createGroup failed: " + reason);
            }
        });
    }

    @Override
    public void onConnectionInfoAvailable(final WifiP2pInfo info) {
        if (info == null || !info.groupFormed) return;
        String ip = info.groupOwnerAddress.getHostAddress();
        stopAutoRediscover();
        if (info.isGroupOwner) {
            statusText.setText("Connected! Role: Server\nIP: " + ip);
            ChatActivity.start(this, ip, true);
        } else {
            statusText.setText("Connected! Role: Client\nServer IP: " + ip);
            ChatActivity.start(this, ip, false);
        }
    }

    public WifiP2pManager.PeerListListener getPeerListListener() {
        return peerListListener;
    }

    private String getDeviceStatus(int statusCode) {
        switch (statusCode) {
            case WifiP2pDevice.AVAILABLE:   return "Available";
            case WifiP2pDevice.INVITED:     return "Invited";
            case WifiP2pDevice.CONNECTED:   return "Connected";
            case WifiP2pDevice.FAILED:      return "Failed";
            case WifiP2pDevice.UNAVAILABLE: return "Unavailable";
            default:                        return "Unknown";
        }
    }
}