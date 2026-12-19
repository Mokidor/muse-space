package top.niunaijun.blackbox.entity.proxy;

import android.os.Parcel;
import android.os.Parcelable;

import org.json.JSONException;
import org.json.JSONObject;

public class AppProxyConfig implements Parcelable {
    public String packageName = "";
    public int userId = 0;
    public boolean enabled = false;
    public String nodeId = "";
    public boolean routeSpaceGms = true;
    public String displayLabel = "";

    public AppProxyConfig() {
    }

    public AppProxyConfig(String packageName, int userId) {
        this.packageName = nonNull(packageName);
        this.userId = userId;
        this.enabled = false;
        this.nodeId = "";
        this.routeSpaceGms = true;
        this.displayLabel = "";
    }

    protected AppProxyConfig(Parcel in) {
        this.packageName = nonNull(in.readString());
        this.userId = in.readInt();
        this.enabled = in.readByte() != 0;
        this.nodeId = nonNull(in.readString());
        this.routeSpaceGms = in.readByte() != 0;
        this.displayLabel = nonNull(in.readString());
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(nonNull(this.packageName));
        dest.writeInt(this.userId);
        dest.writeByte((byte) (this.enabled ? 1 : 0));
        dest.writeString(nonNull(this.nodeId));
        dest.writeByte((byte) (this.routeSpaceGms ? 1 : 0));
        dest.writeString(nonNull(this.displayLabel));
    }

    public AppProxyConfig copy() {
        AppProxyConfig c = new AppProxyConfig();
        c.packageName = nonNull(this.packageName);
        c.userId = this.userId;
        c.enabled = this.enabled;
        c.nodeId = nonNull(this.nodeId);
        c.routeSpaceGms = this.routeSpaceGms;
        c.displayLabel = nonNull(this.displayLabel);
        return c;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("packageName", nonNull(this.packageName));
        obj.put("userId", this.userId);
        obj.put("enabled", this.enabled);
        obj.put("nodeId", nonNull(this.nodeId));
        obj.put("routeSpaceGms", this.routeSpaceGms);
        return obj;
    }

    public static AppProxyConfig fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        AppProxyConfig cfg = new AppProxyConfig();
        cfg.packageName = obj.optString("packageName", "");
        cfg.userId = obj.optInt("userId", 0);
        cfg.enabled = obj.optBoolean("enabled", false);
        cfg.nodeId = obj.optString("nodeId", "");
        cfg.routeSpaceGms = obj.optBoolean("routeSpaceGms", true);
        cfg.displayLabel = "";
        return cfg;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }

    public static final Creator<AppProxyConfig> CREATOR = new Creator<AppProxyConfig>() {
        @Override
        public AppProxyConfig createFromParcel(Parcel in) {
            return new AppProxyConfig(in);
        }

        @Override
        public AppProxyConfig[] newArray(int size) {
            return new AppProxyConfig[size];
        }
    };
}
