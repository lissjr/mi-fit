package com.hanxing.mifit;

import android.content.Context;

/** 云端登录态：AES-GCM 加密后存本机，密钥在 Keystore，别的 App 拿到也解不开 */
public class CloudStore {

    private static android.content.SharedPreferences sp(Context c) {
        return c.getSharedPreferences("cloud", Context.MODE_PRIVATE);
    }

    public static void save(Context c, Cloud cl) {
        sp(c).edit()
                .putString("u", Vault.seal(cl.userId))
                .putString("c", Vault.seal(cl.cUserId))
                .putString("t", Vault.seal(cl.serviceToken))
                .putString("s", Vault.seal(cl.ssecurity))
                .putString("p", Vault.seal(cl.passToken))
                .putString("d", cl.deviceId)
                .putString("r", cl.region)
                .apply();
    }

    public static boolean has(Context c) {
        return Vault.open(sp(c).getString("t", "")).length() > 0;
    }

    public static Cloud load(Context c) {
        Cloud cl = new Cloud();
        cl.userId = Vault.open(sp(c).getString("u", ""));
        cl.cUserId = Vault.open(sp(c).getString("c", ""));
        cl.serviceToken = Vault.open(sp(c).getString("t", ""));
        cl.ssecurity = Vault.open(sp(c).getString("s", ""));
        cl.passToken = Vault.open(sp(c).getString("p", ""));
        cl.deviceId = sp(c).getString("d", "");
        cl.region = sp(c).getString("r", "cn");
        return cl;
    }

    public static void clear(Context c) {
        sp(c).edit().clear().apply();
    }
}
