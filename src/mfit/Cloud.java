package com.hanxing.mifit;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * 小米健康云协议：签名、加密、扫码登录、请求。
 * 全部只读，凭证只在本机保存，不出设备。
 */
public class Cloud {

    public static final String HOST = "https://hlth.io.mi.com/";
    public static final String BASE = "app/v1/";
    public static final String SID = "miothealth";
    private static final String ACCOUNT = "https://account.xiaomi.com";
    private static final String SAFE_PREFIX = "&&&START&&&";
    private static String lastWebCookieHeader = "";

    // ---- 会话状态（登录后填充）----
    public String userId = "";
    public String cUserId = "";
    public String serviceToken = "";
    public String ssecurity = "";
    public String passToken = "";
    public String deviceId = "";
    public String region = "cn";

    public boolean logged() { return serviceToken != null && serviceToken.length() > 0; }

    // =====================================================================
    // 基础算法
    // =====================================================================

    private static final String UTF8 = "UTF-8";

    private static String b64(byte[] v) { return Base64.encodeToString(v, Base64.NO_WRAP); }
    private static byte[] b64d(String v) { return Base64.decode(v, Base64.NO_WRAP); }
    private static String utf8(byte[] v) throws Exception { return new String(v, UTF8); }
    private static byte[] bytes(String v) throws Exception { return v.getBytes(UTF8); }

    public static String sha1B64(String text) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        return b64(md.digest(bytes(text)));
    }

    /** b64( SHA256( b64d(ssecurity) + b64d(nonce) ) ) */
    public static String signedNonce(String ssecurity, String nonce) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(b64d(ssecurity));
        md.update(b64d(nonce));
        return b64(md.digest());
    }

    /** 12 字节随机 nonce：8 随机字节 + 大端 int32 分钟数 */
    public static String makeNonce() {
        long nowMs = System.currentTimeMillis();
        long minutes = nowMs / 60000L;
        byte[] v = new byte[12];
        new Random().nextBytes(v);
        for (int i = 0; i < 8; i++) { /* 随机部分已填 */ }
        v[8] = (byte) (minutes >> 24 & 0xFF);
        v[9] = (byte) (minutes >> 16 & 0xFF);
        v[10] = (byte) (minutes >> 8 & 0xFF);
        v[11] = (byte) (minutes & 0xFF);
        return b64(v);
    }

    /** RC4，构造时丢弃前 1024 字节密钥流，状态可连续使用 */
    public static class Rc4 {
        private int[] s = new int[256];
        private int i = 0, j = 0;

        public Rc4(byte[] key) {
            for (int k = 0; k < 256; k++) s[k] = k;
            int jj = 0;
            for (int k = 0; k < 256; k++) {
                jj = (jj + s[k] + (key[k % key.length] & 0xFF)) & 0xFF;
                int t = s[k]; s[k] = s[jj]; s[jj] = t;
            }
            // 丢弃 1024 字节
            for (int k = 0; k < 1024; k++) {
                i = (i + 1) & 0xFF;
                j = (j + s[i]) & 0xFF;
                int t = s[i]; s[i] = s[j]; s[j] = t;
            }
        }

        public byte[] apply(byte[] data) {
            byte[] out = new byte[data.length];
            for (int n = 0; n < data.length; n++) {
                i = (i + 1) & 0xFF;
                j = (j + s[i]) & 0xFF;
                int t = s[i]; s[i] = s[j]; s[j] = t;
                out[n] = (byte) (data[n] ^ s[(s[i] + s[j]) & 0xFF]);
            }
            return out;
        }
    }

    public static byte[] rc4(byte[] key, byte[] data) { return new Rc4(key).apply(data); }

    /** b64( SHA1( METHOD & path & k=v... & signedNonce ) ) */
    public static String signature(String method, String path, Map<String, String> params, String sn)
            throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append(method.toUpperCase()).append('&').append(path);
        for (Map.Entry<String, String> e : params.entrySet()) {
            sb.append('&').append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append('&').append(sn);
        return sha1B64(sb.toString());
    }

    /** 把一次请求的参数签名并加密，返回完整 query 串 */
    public static String buildQuery(String method, String path, String dataJson,
                                    String ssecurity, String nonce) throws Exception {
        TreeMap<String, String> plain = new TreeMap<String, String>();
        if (dataJson != null) plain.put("data", dataJson);
        String sn = signedNonce(ssecurity, nonce);
        plain.put("rc4_hash__", signature(method, path, plain, sn));

        TreeMap<String, String> enc = new TreeMap<String, String>();
        Rc4 cipher = new Rc4(b64d(sn));
        for (Map.Entry<String, String> e : plain.entrySet()) {
            enc.put(e.getKey(), b64(cipher.apply(bytes(e.getValue()))));
        }
        enc.put("signature", signature(method, path, enc, sn));

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : enc.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), UTF8)).append('=').append(URLEncoder.encode(e.getValue(), UTF8));
        }
        sb.append("&_nonce=").append(URLEncoder.encode(nonce, UTF8));
        return sb.toString();
    }

    /** 解密响应体（b64 -> RC4 -> UTF-8 -> JSON） */
    public static JSONObject decrypt(String body, String nonce, String ssecurity) throws Exception {
        byte[] key = b64d(signedNonce(ssecurity, nonce));
        String text = utf8(rc4(key, b64d(body)));
        return new JSONObject(text);
    }

    // =====================================================================
    // HTTP
    // =====================================================================

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return utf8(bo.toByteArray());
    }

    private String cookie() {
        StringBuilder sb = new StringBuilder();
        sb.append("serviceToken=").append(serviceToken);
        sb.append("; cUserId=").append(cUserId);
        if (userId != null && userId.length() > 0) sb.append("; userId=").append(userId);
        sb.append("; locale=zh_CN");
        return sb.toString();
    }

    /** 带签名请求接口，返回解密后的 JSON（含 code 字段） */
    public JSONObject get(String endpoint, JSONObject data) throws Exception {
        String basePath = endpoint.startsWith("healthapp/") ? endpoint : BASE + endpoint;
        String url = HOST + basePath;
        if (!"cn".equals(region)) url = url.replace("://", "://" + region + ".");
        String signPath = "/" + basePath;

        String nonce = makeNonce();
        String query = buildQuery("GET", signPath, data == null ? null : data.toString(), ssecurity, nonce);

        HttpURLConnection c = (HttpURLConnection) new URL(url + "?" + query).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Cookie", cookie());
        c.setRequestProperty("region_tag", region);
        c.setRequestProperty("User-Agent", "MiFit/5.0 (Android)");

        int status = c.getResponseCode();
        if (status == 401) throw new AuthException("登录已失效");
        if (status < 200 || status >= 300) throw new Exception("HTTP " + status);

        String body = readAll(c.getInputStream());
        JSONObject o = decrypt(body, nonce, ssecurity);
        int code = o.optInt("code", -1);
        if (code != 0) throw new Exception(o.optString("message", "接口返回 " + code));
        return o;
    }

    /** 分页拉完一个列表接口 */
    public List<JSONObject> paged(String endpoint, JSONObject data, String listKey) throws Exception {
        List<JSONObject> out = new ArrayList<JSONObject>();
        JSONObject req = new JSONObject(data.toString());
        for (int page = 0; page < 30; page++) {
            JSONObject resp = get(endpoint, req);
            JSONObject body = resp.optJSONObject("result");
            if (body == null) body = resp;
            org.json.JSONArray arr = body.optJSONArray(listKey);
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.optJSONObject(i);
                    if (it != null) out.add(it);
                }
            }
            if (!body.optBoolean("has_more", false)) break;
            String next = body.optString("next_key", "");
            if (next.length() == 0 || next.equals(req.optString("next_key", ""))) break;
            req.put("next_key", next);
        }
        return out;
    }

    public static class AuthException extends Exception {
        public AuthException(String m) { super(m); }
    }

    // =====================================================================
    // 扫码登录
    // =====================================================================

    public static String newDeviceId() {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) sb.append(Integer.toHexString(r.nextInt(16)).toUpperCase());
        return sb.toString();
    }

    /** 第一步：要一个二维码会话，返回 {loginUrl, qr, lp} */
    public static JSONObject startQr(String deviceId) throws Exception {
        String url = ACCOUNT + "/longPolling/loginUrl?sid=" + SID + "&_json=true";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        if (deviceId != null && deviceId.length() > 0) c.setRequestProperty("Cookie", "deviceId=" + deviceId);

        int status = c.getResponseCode();
        if (status < 200 || status >= 300) throw new Exception("HTTP " + status);
        String body = readAll(c.getInputStream()).trim();
        if (body.startsWith(SAFE_PREFIX)) body = body.substring(SAFE_PREFIX.length());
        JSONObject o = new JSONObject(body);
        if (o.optInt("code", 0) != 0) throw new Exception(o.optString("desc", "登录请求被拒"));
        return o;
    }

    /** 第二步：等用户扫码确认，长轮询（读超时要留足） */
    public static JSONObject pollQr(String lpUrl, String deviceId) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(lpUrl).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(150000);
        if (deviceId != null && deviceId.length() > 0) c.setRequestProperty("Cookie", "deviceId=" + deviceId);

        int status = c.getResponseCode();
        if (status < 200 || status >= 300) throw new Exception("HTTP " + status);
        String body = readAll(c.getInputStream()).trim();
        if (body.startsWith(SAFE_PREFIX)) body = body.substring(SAFE_PREFIX.length());
        JSONObject o = new JSONObject(body);
        if (o.optInt("code", 0) != 0) throw new Exception(o.optString("desc", "登录失败"));
        int sec = o.optInt("securityStatus", 0);
        if (sec != 0) throw new Exception("需要安全验证：" + o.optString("notificationUrl", ""));
        return o;
    }

    public static JSONObject passwordLoginInit(String deviceId) throws Exception {
        return passwordLoginInit(deviceId, null);
    }

    private static JSONObject passwordLoginInit(String deviceId, Map<String, String> jar) throws Exception {
        String url = ACCOUNT + "/pass/serviceLogin?sid=" + SID + "&_json=true&_locale=zh_CN";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", WEB_UA);
        c.setRequestProperty("Cookie", accountCookies(deviceId, cookieHeader(jar)));
        String body = readResponse(c);
        collectCookies(c, jar);
        JSONObject o = parseAccountJson(body);
        if (o.optString("_sign", "").length() == 0) {
            throw new Exception(o.optString("description", "登录初始化失败"));
        }
        return o;
    }

    /** 账号密码直登；验证码/二次验证由返回字段判断后回退官方网页。 */
    public static JSONObject passwordLogin(String user, String password, String deviceId) throws Exception {
        Map<String, String> jar = new java.util.LinkedHashMap<>();
        String did = (deviceId == null || deviceId.trim().length() == 0) ? newDeviceId() : deviceId;
        JSONObject init = passwordLoginInit(did, jar);
        String sign = init.optString("_sign", "");
        String callback = init.optString("callback", "");
        String qs = init.optString("qs", "");
        String serviceParam = init.optString("serviceParam", "");

        MessageDigest md5 = MessageDigest.getInstance("MD5");
        byte[] digest = md5.digest(password.getBytes(UTF8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02X", b & 0xff));
        String hash = hex.toString();

        java.util.LinkedHashMap<String, String> form = new java.util.LinkedHashMap<>();
        form.put("sid", SID);
        form.put("hash", hash);
        form.put("callback", callback);
        form.put("qs", qs);
        form.put("serviceParam", serviceParam);
        String[] userCrypto = encryptWebUser(user);
        form.put("user", userCrypto[0]);
        form.put("_sign", sign);
        form.put("_json", "true");
        form.put("captCode", "");
        form.put("policyName", "miaccount");
        form.put("bizDeviceType", "");
        form.put("needTheme", "false");
        form.put("theme", "");
        form.put("showActiveX", "false");

        byte[] data = encodeForm(form).getBytes(UTF8);
        HttpURLConnection c = (HttpURLConnection) new URL(ACCOUNT + "/pass/serviceLoginAuth2").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(false);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        c.setRequestProperty("User-Agent", WEB_UA);
        c.setRequestProperty("Origin", ACCOUNT);
        c.setRequestProperty("Referer", init.optString("location",
                ACCOUNT + "/fe/service/login?_json=true&sid=" + SID));
        c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setRequestProperty("Cookie", accountCookies(did, cookieHeader(jar)));
        if (userCrypto[1].length() > 0) c.setRequestProperty("EUI", userCrypto[1]);
        c.getOutputStream().write(data);
        String body = readResponse(c);
        collectCookies(c, jar);
        lastWebCookieHeader = accountCookies(did, cookieHeader(jar));
        return parseAccountJson(body);
    }

    public static final String WEB_UA =
            "Mozilla/5.0 (Linux; Android 16; 24031PN0DC) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final String WEB_RSA_PUBLIC_KEY =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQCYEVrK/4Mahiv0pUJgTybx4J9P5dUT/Y0PuwMbk"
                    + "+gMU+jrZnBiXGv6/hCH1avIhoBcE535F8nJQQN3UavZdFkYidsoXuEnat3+eVTp3FslyhRwIBDF09v4vDhRtxFOT"
                    + "+R7uH7h/mzmyA2/+lfIMWGIrffXprYizbV76+YQKhoqFQIDAQAB";

    /**
     * 小米网页新版加密：AES-CBC/PKCS7 加密 user，同时生成 EUI 风控头。
     * 返回 [AES(user), EUI]；加密失败时回退明文，由服务端决定是否放行。
     */
    private static String[] encryptWebUser(String user) {
        try {
            String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*";
            Random random = new Random();
            StringBuilder keyText = new StringBuilder(16);
            for (int i = 0; i < 16; i++) keyText.append(alphabet.charAt(random.nextInt(alphabet.length())));
            byte[] key = keyText.toString().getBytes(UTF8);
            byte[] iv = "0102030405060708".getBytes(UTF8);

            javax.crypto.Cipher aes = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
            aes.init(javax.crypto.Cipher.ENCRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(key, "AES"),
                    new javax.crypto.spec.IvParameterSpec(iv));
            String encryptedUser = Base64.encodeToString(
                    aes.doFinal(user.getBytes(UTF8)), Base64.NO_WRAP);

            byte[] wrappedKeyInput = Base64.encodeToString(key, Base64.NO_WRAP).getBytes(UTF8);
            java.security.spec.X509EncodedKeySpec spec =
                    new java.security.spec.X509EncodedKeySpec(Base64.decode(WEB_RSA_PUBLIC_KEY, Base64.NO_WRAP));
            java.security.PublicKey pk = java.security.KeyFactory.getInstance("RSA").generatePublic(spec);
            javax.crypto.Cipher rsa = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(javax.crypto.Cipher.ENCRYPT_MODE, pk);
            String wrappedKey = Base64.encodeToString(
                    rsa.doFinal(wrappedKeyInput), Base64.NO_WRAP);
            String fields = Base64.encodeToString("user".getBytes(UTF8), Base64.NO_WRAP);
            return new String[] {encryptedUser, wrappedKey + "." + fields};
        } catch (Exception ignored) {
            return new String[] {user, ""};
        }
    }

    public static String getLastWebCookieHeader() {
        return lastWebCookieHeader == null ? "" : lastWebCookieHeader;
    }

    private static String cookieHeader(Map<String, String> jar) {
        if (jar == null || jar.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static void collectCookies(HttpURLConnection c, Map<String, String> jar) {
        if (jar == null) return;
        List<String> headers = c.getHeaderFields().get("Set-Cookie");
        if (headers == null) return;
        for (String header : headers) {
            int semi = header.indexOf(';');
            String pair = semi >= 0 ? header.substring(0, semi) : header;
            int eq = pair.indexOf('=');
            if (eq > 0) jar.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
        }
    }

    private static String accountCookies(String deviceId, String extra) {
        StringBuilder sb = new StringBuilder();
        sb.append("deviceId=").append(deviceId == null ? newDeviceId() : deviceId);
        sb.append("; pass_ua=web; uLocale=zh_CN; sdkVersion=accountsdk-18.8.15");
        if (extra != null && extra.length() > 0) sb.append("; ").append(extra);
        return sb.toString();
    }

    private static String encodeForm(Map<String, String> form) throws Exception {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(URLEncoder.encode(e.getKey(), UTF8));
            sb.append('=');
            sb.append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), UTF8));
        }
        return sb.toString();
    }

    private static String readResponse(HttpURLConnection c) throws Exception {
        InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) in = c.getInputStream();
        try {
            return readAll(in).trim();
        } finally {
            in.close();
        }
    }

    private static JSONObject parseAccountJson(String body) throws Exception {
        if (body.startsWith(SAFE_PREFIX)) body = body.substring(SAFE_PREFIX.length());
        return new JSONObject(body);
    }

    /** 问云端要运动明细文件（逐秒记录 / GPS）的下载链接 */
    public JSONObject genDownload(String did, org.json.JSONArray items) throws Exception {
        String path = "healthapp/service/gen_download_url";
        String signPath = "/service/gen_download_url";
        JSONObject data = new JSONObject();
        data.put("did", did);
        data.put("items", items);

        String nonce = makeNonce();
        String query = buildQuery("GET", signPath, data.toString(), ssecurity, nonce);

        HttpURLConnection c = (HttpURLConnection) new URL(HOST + path + "?" + query).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Cookie", cookie());
        c.setRequestProperty("region_tag", region);
        c.setRequestProperty("User-Agent", "MiFit/5.0 (Android)");

        int status = c.getResponseCode();
        if (status == 401) throw new AuthException("登录已失效");
        if (status < 200 || status >= 300) throw new Exception("HTTP " + status);

        String body = readAll(c.getInputStream());
        JSONObject o = decrypt(body, nonce, ssecurity);
        int code = o.optInt("code", -1);
        if (code != 0) throw new Exception(o.optString("message", "接口返回 " + code));
        return o;
    }

    /** 用 passToken 换服务 token：App 内账号密码登录后走这条，不需要再扫码 */
    public void loginByPassToken(String passToken, String userId, String cUserId, String deviceId) throws Exception {
        if (passToken == null || passToken.length() == 0) throw new Exception("没拿到登录凭据");
        String url = ACCOUNT + "/pass/serviceLogin?sid=" + SID + "&_json=true";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        StringBuilder ck = new StringBuilder();
        if (userId != null && userId.length() > 0) ck.append("userId=").append(userId).append("; ");
        ck.append("passToken=").append(passToken);
        if (deviceId != null && deviceId.length() > 0) ck.append("; deviceId=").append(deviceId);
        c.setRequestProperty("Cookie", ck.toString());
        c.setRequestProperty("User-Agent", "MiFit/5.0 (Android)");

        int status = c.getResponseCode();
        String body = readAll(status >= 200 && status < 300 ? c.getInputStream() : c.getErrorStream());
        if (!body.startsWith(SAFE_PREFIX)) throw new Exception("账号服务返回异常");
        JSONObject login = new JSONObject(body.substring(SAFE_PREFIX.length()));
        if (!login.has("location")) {
            String why = login.optString("description", "");
            if (why.length() == 0) why = login.optString("result", "code " + login.optString("code", "?"));
            throw new Exception("登录没被确认：" + why);
        }
        this.passToken = passToken;
        this.userId = userId == null ? "" : userId;
        this.cUserId = cUserId == null ? "" : cUserId;
        this.deviceId = deviceId == null ? "" : deviceId;
        exchangeSts(login, deviceId);
        if (!logged()) throw new Exception("没拿到服务 token");
    }

    /** 第三步：拿登录结果换服务 token（STS） */
    public void exchangeSts(JSONObject login, String deviceId) throws Exception {
        String location = login.optString("location", "");
        if (!location.startsWith("https://")) throw new Exception("STS 地址不安全");
        String nonce = String.valueOf(login.optLong("nonce", 0));
        String ssec = login.optString("ssecurity", "");
        String clientSign = sha1B64("nonce=" + nonce + "&" + ssec);

        HttpURLConnection c = (HttpURLConnection) new URL(
                location + (location.contains("?") ? "&" : "?")
                        + "clientSign=" + URLEncoder.encode(clientSign, UTF8) + "&_userIdNeedEncrypt=true").openConnection();
        c.setRequestMethod("GET");
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);

        int status = c.getResponseCode();
        if (status != 200 && status != 302) throw new Exception("STS HTTP " + status);

        List<String> setCookies = new ArrayList<String>();
        for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
            if (e.getKey() == null || !"Set-Cookie".equalsIgnoreCase(e.getKey())) continue;
            if (e.getValue() != null) setCookies.addAll(e.getValue());
        }
        String token = null;
        for (String h : setCookies) {
            String pair = h.split(";")[0];
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).trim();
            String v = pair.substring(eq + 1).trim();
            if (name.equals(SID + "_serviceToken") || name.equals("serviceToken")) {
                token = v;
            } else if (name.equals("cUserId")) {
                cUserId = v;
            }
        }
        if (token == null) throw new Exception("没拿到服务 token");

        this.serviceToken = token;
        this.ssecurity = ssec;
        this.userId = String.valueOf(login.optLong("userId", 0));
        if (cUserId == null || cUserId.length() == 0) cUserId = login.optString("cUserId", "");
        this.passToken = login.optString("passToken", "");
        this.deviceId = deviceId;
        this.region = "cn";
    }
}
