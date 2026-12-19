/* SPDX-License-Identifier: Apache-2.0 */
package com.android.server.locksettings;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.android.internal.widget.LockscreenCredential;

import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/** Owner only. Never read or migrate V109 trial records. */
final class ValkyEmergencyPin {
    private static final String NAME = "vsc_reset_v1";
    private static final String ALIAS = "valkyos.emergency.reset.v1";
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String ALGORITHM = "HmacSHA256";
    private boolean mPending;

    static boolean validPair(byte[] normal, byte[] candidate) {
        if (normal.length != candidate.length || candidate.length < 4 || candidate.length > 16) return false;
        int differences = 0;
        for (int i = 0; i < candidate.length; i++) {
            if (candidate[i] < '0' || candidate[i] > '9') return false;
            if (normal[i] != candidate[i]) differences++;
        }
        return differences >= 2;
    }

    private static byte[] tag(long id, byte[] pin, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key == null) {
            if (!create) return null;
            KeyGenerator generator = KeyGenerator.getInstance(ALGORITHM, PROVIDER);
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256).setKeySize(256).build());
            key = generator.generateKey();
        }
        Mac mac = Mac.getInstance(ALGORITHM);
        mac.init(key);
        mac.update(ByteBuffer.allocate(8).putLong(id).array());
        return mac.doFinal(pin);
    }

    synchronized int status(LockSettingsStorage storage, long id) {
        if (id == 0 || storage.readSyntheticPasswordState(0, id, NAME) == null) return 0;
        return 1;
    }

    synchronized boolean configure(LockSettingsStorage storage, long id,
            LockscreenCredential owner, LockscreenCredential candidate) {
        if (mPending || id == 0 || !owner.isPin() || candidate == null) return false;
        try {
            if (candidate.isNone()) {
                storage.deleteSyntheticPasswordState(0, id, NAME);
                storage.syncSyntheticPasswordState(0);
                return status(storage, id) == 0;
            }
            if (!candidate.isPin() || !validPair(owner.getCredential(), candidate.getCredential())) {
                return false;
            }
            byte[] record = tag(id, candidate.getCredential(), true);
            storage.writeSyntheticPasswordState(0, id, NAME, record);
            storage.syncSyntheticPasswordState(0);
            return Arrays.equals(record, storage.readSyntheticPasswordState(0, id, NAME));
        } catch (Exception e) {
            return false;
        }
    }

    synchronized boolean matches(LockSettingsStorage storage, long id, LockscreenCredential pin) {
        if (id == 0 || !pin.isPin() || pin.size() < 4 || pin.size() > 16) return false;
        try {
            byte[] record = storage.readSyntheticPasswordState(0, id, NAME);
            if (record == null || record.length != 32) return false;
            byte[] attempt = tag(id, pin.getCredential(), false);
            return attempt != null && MessageDigest.isEqual(record, attempt);
        } catch (Exception ignored) {
            return false;
        }
    }

    interface Reset {
        void run() throws java.io.IOException;
    }

    // Recovery waits for a broadcast. Never run it on a Binder or main thread.
    synchronized void requestReset(Reset reset) {
        if (mPending) return;
        mPending = true;
        new Thread(() -> {
            try {
                reset.run();
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Slog.e("ValkyEmergency", "Factory reset failed");
            } finally {
                synchronized (ValkyEmergencyPin.this) {
                    mPending = false;
                }
            }
        }, "ValkyReset").start();
    }
}
