package com.example.project;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.ContextCompat;

public class SosManager {

    public interface SosCallback {
        void onSosReady(String sosBody);
        void onSosError(String reason);
    }

    private static final String TAG        = WiFiDirectActivity.TAG;
    private static final long   TIMEOUT_MS = 8_000;

    private final Context         context;
    private final LocationManager locationManager;
    private final Handler         mainHandler = new Handler(Looper.getMainLooper());

    private LocationListener activeListener;
    private volatile boolean fired = false;

    public SosManager(Context context) {
        this.context         = context.getApplicationContext();
        this.locationManager = (LocationManager)
                this.context.getSystemService(Context.LOCATION_SERVICE);
    }

    @SuppressLint("MissingPermission")
    public void fetchLocationAndBuildSos(String senderNick, SosCallback callback) {
        fired = false;

        // DEMO MODE: return a fake location instantly so SOS works on emulator
        if (WiFiDirectActivity.DEMO_MODE) {
            mainHandler.postDelayed(() -> {
                // Fake coordinates — New Delhi, India as example
                String body = "⚠️ EMERGENCY ALERT ⚠️\n"
                        + "I need help! My location:\n"
                        + "Lat:       28.6139\n"
                        + "Lon:       77.2090\n"
                        + "Accuracy:  ±DEMO m\n"
                        + "Maps link: https://maps.google.com/?q=28.6139,77.2090\n"
                        + "(Demo mode — GPS not available on emulator)";
                callback.onSosReady(body);
            }, 1000); // simulate 1 second GPS fetch delay
            return;
        }

        if (!hasLocationPermission()) {
            mainHandler.post(() ->
                    callback.onSosError("Location permission not granted.")
            );
            return;
        }

        Location lastKnown = getBestLastKnown();

        // If we already have a fresh fix, use it immediately
        if (lastKnown != null && isLocationFreshEnough(lastKnown)) {
            buildAndFire(callback, lastKnown);
            return;
        }

        activeListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                locationManager.removeUpdates(this);
                mainHandler.removeCallbacksAndMessages(null);
                buildAndFire(callback, location);
            }
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };

        boolean requested = false;
        if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 0, 0,
                    activeListener, Looper.getMainLooper());
            requested = true;
        }
        if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 0, 0,
                    activeListener, Looper.getMainLooper());
            requested = true;
        }

        if (!requested) {
            if (lastKnown != null) {
                buildAndFire(callback, lastKnown);
            } else {
                mainHandler.post(() ->
                        callback.onSosError("No location provider enabled. Turn on GPS.")
                );
            }
            return;
        }

        // Timeout fallback
        mainHandler.postDelayed(() -> {
            if (fired) return;
            if (activeListener != null) locationManager.removeUpdates(activeListener);
            if (lastKnown != null) {
                buildAndFire(callback, lastKnown);
            } else {
                fired = true;
                callback.onSosError("GPS timed out. Enable Location and retry.");
            }
        }, TIMEOUT_MS);
    }

    public void cancel() {
        fired = true;
        if (activeListener != null) {
            locationManager.removeUpdates(activeListener);
            activeListener = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
    }

    private void buildAndFire(SosCallback callback, Location location) {
        if (fired) return;
        fired = true;

        double lat      = location.getLatitude();
        double lon      = location.getLongitude();
        String accuracy = String.format("±%.0f m", location.getAccuracy());
        String mapsLink = "https://maps.google.com/?q=" + lat + "," + lon;

        String body = "⚠️ EMERGENCY ALERT ⚠️\n"
                + "I need help! My location:\n"
                + "Lat:       " + lat + "\n"
                + "Lon:       " + lon + "\n"
                + "Accuracy:  " + accuracy + "\n"
                + "Maps link: " + mapsLink;

        callback.onSosReady(body);
    }

    @SuppressLint("MissingPermission")
    private Location getBestLastKnown() {
        try {
            Location gps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            Location net = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (gps != null && net != null)
                return gps.getAccuracy() <= net.getAccuracy() ? gps : net;
            return gps != null ? gps : net;
        } catch (Exception e) {
            Log.e(TAG, "getLastKnownLocation: " + e.getMessage());
            return null;
        }
    }

    private boolean isLocationFreshEnough(Location loc) {
        return System.currentTimeMillis() - loc.getTime() < 2 * 60 * 1000;
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }
}