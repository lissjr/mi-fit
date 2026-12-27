package com.hanxing.mifit;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 云端运动明细文件：算文件名、下载、解密。
 * 文件是 AES-CBC 加密的二进制，解密后交给 Track.analyze 解析。
 */
public class Fds {

    public static final int RECORD = 0;
    public static final int GPS = 2;

    private static final String IV = "1234567887654321";

    /** 文件名后缀：b64url(时间+时区+格式) + "_" + b64url(sha1(sid)) */
    public static String suffix(String sid, long time, int tz15, int proto, int fileType) throws Exception {
        byte[] key = new byte[6];
        key[0] = (byte) (time & 0xFF);
        key[1] = (byte) ((time >> 8) & 0xFF);
        key[2] = (byte) ((time >> 16) & 0xFF);
        key[3] = (byte) ((time >> 24) & 0xFF);
        key[4] = (byte) tz15;
        key[5] = (byte) (((1 << 7) + (proto << 2) + fileType) & 0xFF);
        byte[] dig = MessageDigest.getInstance("SHA-1").digest(sid.getBytes("UTF-8"));
        return b64url(key) + "_" + b64url(dig);
    }

    /** 服务端返回的文件 map 用的键 */
    public static String serverKey(String suffix, long time) {
        return suffix + "_" + time;
    }

    private static String b64url(byte[] v) {
        return Base64.encodeToString(v, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static byte[] unb64url(String v) {
        String s = v == null ? "" : v.trim();
        int pad = s.indexOf('=');
        if (pad >= 0) s = s.substring(0, pad);
        return Base64.decode(s, Base64.URL_SAFE | Base64.NO_WRAP);
    }

    /** 下载：链接自带签名，不带任何 cookie */
    public static byte[] fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        int st = c.getResponseCode();
        if (st < 200 || st >= 300) throw new Exception("下载失败 HTTP " + st);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    /** 解密：AES-CBC + 固定 IV，内容是 base64url 密文（可能裹在 JSON 字符串引号里） */
    public static byte[] decrypt(byte[] body, String keyB64) throws Exception {
        String text = new String(body, "ASCII").trim();
        if (text.startsWith("\"")) {
            int last = text.lastIndexOf('"');
            text = last > 0 ? text.substring(1, last) : text.substring(1);
        }
        byte[] ct = unb64url(text);
        byte[] key = unb64url(keyB64);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(IV.getBytes("UTF-8")));
        return c.doFinal(ct);
    }
}
