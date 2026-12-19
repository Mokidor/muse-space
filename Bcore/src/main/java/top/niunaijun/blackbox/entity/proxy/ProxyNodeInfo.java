package top.niunaijun.blackbox.entity.proxy;

import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

public class ProxyNodeInfo implements Parcelable {
    public static final int SOURCE_EMBEDDED = 0;
    public static final int SOURCE_EXTERNAL_MIHOMO = 1;
    public static final int SOURCE_MANUAL_ENDPOINT = 2;

    public static final int PROXY_TYPE_NONE = 0;
    public static final int PROXY_TYPE_SOCKS5 = 1;
    public static final int PROXY_TYPE_HTTP = 2;

    public String id = "";
    public String name = "";
    public int sourceType = SOURCE_EMBEDDED;
    public String protocol = "";
    public String server = "";
    public int port = 0;
    public int localProxyType = PROXY_TYPE_SOCKS5;
    public String authUser = "";
    public String authPass = "";
    public String mihomoProxyJson = "";
    public String controllerUrl = "";
    public String controllerSecret = "";
    public String selectorGroup = "";
    public String externalTargetName = "";
    public int lastDelayMs = -1;
    public String sourceTag = "";

    public ProxyNodeInfo() {
    }

    protected ProxyNodeInfo(Parcel in) {
        this.id = nonNull(in.readString());
        this.name = nonNull(in.readString());
        this.sourceType = in.readInt();
        this.protocol = nonNull(in.readString());
        this.server = nonNull(in.readString());
        this.port = in.readInt();
        this.localProxyType = in.readInt();
        this.authUser = nonNull(in.readString());
        this.authPass = nonNull(in.readString());
        this.mihomoProxyJson = nonNull(in.readString());
        this.controllerUrl = nonNull(in.readString());
        this.controllerSecret = nonNull(in.readString());
        this.selectorGroup = nonNull(in.readString());
        this.externalTargetName = nonNull(in.readString());
        this.lastDelayMs = in.readInt();
        this.sourceTag = nonNull(in.readString());
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(nonNull(this.id));
        dest.writeString(nonNull(this.name));
        dest.writeInt(this.sourceType);
        dest.writeString(nonNull(this.protocol));
        dest.writeString(nonNull(this.server));
        dest.writeInt(this.port);
        dest.writeInt(this.localProxyType);
        dest.writeString(nonNull(this.authUser));
        dest.writeString(nonNull(this.authPass));
        dest.writeString(nonNull(this.mihomoProxyJson));
        dest.writeString(nonNull(this.controllerUrl));
        dest.writeString(nonNull(this.controllerSecret));
        dest.writeString(nonNull(this.selectorGroup));
        dest.writeString(nonNull(this.externalTargetName));
        dest.writeInt(this.lastDelayMs);
        dest.writeString(nonNull(this.sourceTag));
    }

    public ProxyNodeInfo copy() {
        ProxyNodeInfo c = new ProxyNodeInfo();
        c.id = nonNull(this.id);
        c.name = nonNull(this.name);
        c.sourceType = this.sourceType;
        c.protocol = nonNull(this.protocol);
        c.server = nonNull(this.server);
        c.port = this.port;
        c.localProxyType = this.localProxyType;
        c.authUser = nonNull(this.authUser);
        c.authPass = nonNull(this.authPass);
        c.mihomoProxyJson = nonNull(this.mihomoProxyJson);
        c.controllerUrl = nonNull(this.controllerUrl);
        c.controllerSecret = nonNull(this.controllerSecret);
        c.selectorGroup = nonNull(this.selectorGroup);
        c.externalTargetName = nonNull(this.externalTargetName);
        c.lastDelayMs = this.lastDelayMs;
        c.sourceTag = nonNull(this.sourceTag);
        return c;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", nonNull(this.id));
        obj.put("name", nonNull(this.name));
        obj.put("sourceType", this.sourceType);
        obj.put("protocol", nonNull(this.protocol));
        obj.put("server", nonNull(this.server));
        obj.put("port", this.port);
        obj.put("localProxyType", this.localProxyType);
        obj.put("authUser", nonNull(this.authUser));
        obj.put("authPass", nonNull(this.authPass));
        obj.put("mihomoProxyJson", nonNull(this.mihomoProxyJson));
        obj.put("controllerUrl", nonNull(this.controllerUrl));
        obj.put("controllerSecret", nonNull(this.controllerSecret));
        obj.put("selectorGroup", nonNull(this.selectorGroup));
        obj.put("externalTargetName", nonNull(this.externalTargetName));
        obj.put("lastDelayMs", this.lastDelayMs);
        obj.put("sourceTag", nonNull(this.sourceTag));
        return obj;
    }

    public static ProxyNodeInfo fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        ProxyNodeInfo info = new ProxyNodeInfo();
        info.id = obj.optString("id", "");
        info.name = obj.optString("name", "");
        info.sourceType = obj.optInt("sourceType", SOURCE_EMBEDDED);
        info.protocol = obj.optString("protocol", "");
        info.server = obj.optString("server", "");
        info.port = obj.optInt("port", 0);
        info.localProxyType = obj.optInt("localProxyType", PROXY_TYPE_SOCKS5);
        info.authUser = obj.optString("authUser", "");
        info.authPass = obj.optString("authPass", "");
        info.mihomoProxyJson = obj.optString("mihomoProxyJson", "");
        info.controllerUrl = obj.optString("controllerUrl", "");
        info.controllerSecret = obj.optString("controllerSecret", "");
        info.selectorGroup = obj.optString("selectorGroup", "");
        info.externalTargetName = obj.optString("externalTargetName", "");
        info.lastDelayMs = obj.optInt("lastDelayMs", -1);
        info.sourceTag = obj.optString("sourceTag", "");
        return info;
    }

    public String buildDisplayLabel() {
        String proto = !TextUtils.isEmpty(this.protocol)
                ? this.protocol.trim().toUpperCase(Locale.US)
                : (this.localProxyType == PROXY_TYPE_HTTP ? "HTTP" : "SOCKS5");
        String labelName = !TextUtils.isEmpty(this.name)
                ? this.name.trim()
                : (!TextUtils.isEmpty(this.server) && this.port > 0 ? this.server + ":" + this.port : "");
        if (TextUtils.isEmpty(labelName)) {
            return proto;
        }
        if (TextUtils.isEmpty(proto)) {
            return labelName;
        }
        return proto + " · " + labelName;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }

    public static final Creator<ProxyNodeInfo> CREATOR = new Creator<ProxyNodeInfo>() {
        @Override
        public ProxyNodeInfo createFromParcel(Parcel in) {
            return new ProxyNodeInfo(in);
        }

        @Override
        public ProxyNodeInfo[] newArray(int size) {
            return new ProxyNodeInfo[size];
        }
    };
}
