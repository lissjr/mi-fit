package com.hanxing.mifit;

/**
 * 异常转人话：技术细节只留在 logcat，界面上永远只显示一句用户能看懂、能照做的话。
 * 所有界面上的“失败/错误”文案都必须从这里过一遍，禁止直接把 e.getMessage() 拼进去。
 */
public class Say {

    /** 已经是人话的错误，catch 里原样展示，不再二次翻译 */
    public static class Human extends Exception {
        public Human(String m) { super(m); }
    }

    /** 认得的错误转一句人话；认不出返回 null，交给调用方决定兜底文案 */
    public static String match(Throwable t) {
        if (t instanceof Human && t.getMessage() != null) return t.getMessage();
        String m = t == null ? "" : String.valueOf(t.getMessage());
        String s = m.toLowerCase(java.util.Locale.US);
        if (s.length() == 0 || s.equals("null")) return null;
        if (s.contains("unable to resolve host") || s.contains("unknownhost")
                || s.contains("no address associated")) return "连不上服务器：检查手机网络（或代理）再试";
        if (s.contains("timed out") || s.contains("timeout")) return "连接超时，再试一次";
        if (s.contains("ssl") || s.contains("handshake") || s.contains("certificate"))
            return "安全连接失败：检查网络或手机时间";
        if (s.contains("401") || s.contains("unauthor") || s.contains("token")
                || s.contains("expired")) return "登录失效了，重新登录一次";
        if (s.contains("no such file") || s.contains("not exist")) return "文件不在，可能还没同步过";
        if (s.contains("permission denied") || s.contains("eacces")) return "权限不足：到 root 管理器给本 App 授权";
        if (s.contains("enospc") || s.contains("no space")) return "手机存储空间不够了";
        if (s.contains("sqlite")) return "小米运动健康的数据格式变了，这个版本还读不了";
        if (s.contains("账号或密码")) return "账号或密码不对";
        if (s.contains("两步验证")) return "这个账号开了两步验证，暂不支持";
        if (s.contains("json") || s.contains("parse")) return "服务器返回的数据看不懂，等会儿再试";
        if (s.contains("403") || s.contains("forbidden")) return "账号没权限或登录失效，重新登录一次";
        if (s.contains("404")) return "服务器那边找不到这条数据";
        if (s.contains("http 5") || s.contains("500") || s.contains("502") || s.contains("503"))
            return "服务器暂时不可用，等会儿再试";
        return null;
    }

    public static String human(Throwable t, String fallback) {
        String hit = match(t);
        if (hit != null) return hit;
        return fallback == null ? "没成功，再试一次" : fallback;
    }
}
