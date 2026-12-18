package top.niunaijun.blackbox.core.system;

import android.app.ActivityManager.RunningAppProcessInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class OwnerChecks {
    public static void test() {
        ProcessRecord a = new ProcessRecord(), b = new ProcessRecord();
        a.pid = 90; a.userId = 7; a.bpid = 0;
        b.pid = 91; b.userId = 8; b.bpid = 1;
        List<ProcessRecord> records = List.of(a,b);
        RunningAppProcessInfo p = new RunningAppProcessInfo(90, "p0");
        List<RunningAppProcessInfo> running = List.of(p, new RunningAppProcessInfo(91,"p1"));
        assert MuseProcesses.matches(a,7,records,running);
        assert !MuseProcesses.matches(a,8,records,running);
        assert !MuseProcesses.matches(a,7,records,null);
        assert !MuseProcesses.matches(a,7,List.of(b),running);
        assert MuseProcesses.vacant(7,records,running)==-1;
        assert MuseProcesses.vacant(7,List.of(b),running)==2;
        assert MuseProcesses.vacant(7,List.of(),null)==-1;
        b.bpid = 0;
        assert !MuseProcesses.matches(a,7,records,running);
        b.bpid = 1;
        p.pid = 93;
        assert !MuseProcesses.matches(a,7,records,running);
        p.pid = 90;
        p.uid = 9;
        assert !MuseProcesses.matches(a,7,records,running);
        p.uid = 1;
        a.bActivityThread.live = false;
        assert !MuseProcesses.matches(a,7,records,running);
        Map<Integer,Map<String,ProcessRecord>> map = new HashMap<>();
        map.put(7,new HashMap<>(Map.of(a.processName,a)));
        map.put(8,new HashMap<>(Map.of(b.processName,b)));
        assert !MuseProcesses.removeExact(map,8,a);
        assert MuseProcesses.removeExact(map,7,a);
        assert map.size()==1 && map.get(8).get(b.processName)==b;
        System.out.println("PASS reused slot/pid, wrong uid, dead binder, ambiguous process, identity-only removal");
    }
}
