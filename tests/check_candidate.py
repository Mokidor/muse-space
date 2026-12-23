"""Inspect actual R8 output with SDK 35 tools. Run from the project root."""
import os,re,subprocess,sys,zipfile
from pathlib import Path
apk=Path(sys.argv[1]) if len(sys.argv)>1 else Path("app/build/outputs/apk/release/MuseSpace-1.3.29-UNSIGNED.apk")
sdk=Path(os.environ['ANDROID_HOME'])/'build-tools'/'35.0.0'
def run(tool,*args):
    return subprocess.check_output([sdk/tool,*args]).decode(errors="replace")
info=run('aapt','dump','badging',apk)
pkg='com.local.musespace'
ns='top.niunaijun.blackboxa.view.main.'
assert "package: name='com.local.musespace' versionCode='459' versionName='1.3.29'" in info
assert 'application-debuggable' not in info and "native-code: 'arm64-v8a'" in info
assert "application-label:'Muse Space'" in info and f"launchable-activity: name='{ns}WelcomeActivity'" in info
print("PASS package, version, release, launch activity, label and ABI")
xml=run('aapt','dump','xmltree',apk,'AndroidManifest.xml')
assert 'spacetrace' not in xml and '${' not in xml
authorities=re.findall(r'android:authorities\(.*?\)="([^"]+)"',xml)
assert len(set(authorities))==len(authorities)==53
assert set(authorities)=={pkg+'.proxy_content_provider_'+str(i) for i in range(50)}|{pkg+'.blackbox.FileProvider',pkg+'.blackbox.SystemCallProvider',pkg+'.androidx-startup'}
print('PASS 53 provider authorities with release prefix')
for name in [ns+'DualEntryActivity','top.niunaijun.blackbox.ColdWindowService']:
    block,=[b for b in re.split(r'^      E: ',xml,flags=re.M) if '"'+name+'"' in b]
    assert re.search(r'android:enabled\(.*?\)=\(type 0x12\)0xffffffff',block)
    assert re.search(r'android:exported\(.*?\)=\(type 0x12\)0x0\b',block)
    assert 'intent-filter' not in block
    if 'Activity' in name:
        for k in ('excludeFromRecents','noHistory'):assert re.search(r'android:'+k+r'\(.*?\)=\(type 0x12\)0xffffffff',block)
print('PASS private enabled pin activity and window endpoint')
assert ns+'ShortcutActivity' in xml
service, = [block for block in re.split(r'^      E: ',xml,flags=re.M) if '"'+ns+'DiagnosticJob"' in block]
assert 'android.permission.BIND_JOB_SERVICE' in service and 'intent-filter' not in service
assert re.search(r'android:exported\(.*?\)=\(type 0x12\)0x0\b',service)
assert 'android.permission.RECEIVE_BOOT_COMPLETED' in info
print('PASS private diagnostic service and reboot permission')
perms=lambda s:sorted(r for r in s.splitlines() if r.startswith('uses-permission'))
assert len(perms(info))==25
if len(sys.argv)>2:
    prev=run('aapt','dump','badging',sys.argv[2]).replace(pkg+'.spacetrace',pkg)
    assert perms(info)==perms(prev)
    print('PASS permission parity against supplied comparison APK')
run('zipalign','-c','-P','16','4',apk)
signed=subprocess.run([sdk/'apksigner','verify','--print-certs',apk],capture_output=True,text=True)
assert signed.returncode and 'Missing META-INF/MANIFEST.MF' in signed.stderr+signed.stdout
assert b'APK Sig Block 42' not in apk.read_bytes()
with zipfile.ZipFile(apk) as z:
    assert z.testzip() is None and not any(re.match(r'META-INF/[^/]+\.(RSA|SF|DSA|EC)$',n,re.I) for n in z.namelist())
    assert 'lib/arm64-v8a/libblackbox.so' in z.namelist()
    dex=b''.join(z.read(n) for n in z.namelist() if n.endswith('.dex'))
print('PASS ZIP integrity, native library, alignment and no signature')
for name in [b"markPresenceSurfaceVisible", b"musespace_presence", b"AuraAppLifecycleManager", b"skipPresence"]:
    assert name not in dex, name
assert b"guest_lifecycle" in dex
print('PASS no forced visibility in release DEX, native lifecycle marker present')
dump=run('dexdump',apk)
cfg=dump.split("Class descriptor  : 'Ltop/niunaijun/blackboxa/BuildConfig;'",1)[1].split("Direct methods",1)[0]
for k,v in [('DEBUG','false'),('APPLICATION_ID','"com.local.musespace"'),('BUILD_TYPE','"release"'),('VERSION_CODE','459'),('VERSION_NAME','"1.3.29"')]:
    assert re.search("name +: '"+k+"'.*?value +: "+re.escape(v),cfg,re.S),k
print('PASS actual DEX BuildConfig')
for name in ['FirstPage','SessionRecovery','SpaceSessions','MusePins','HelpActivity','DualLab','DualPins','DualLedger','ColdPlan','ColdPermit','DualBinding','MarkerLab','RestartGrant','DualEntryActivity','ShortcutActivity','MainActivity','WelcomeActivity']:
    assert "Class descriptor  : 'L"+ns.replace('.','/')+name+";'" in dump,name
for name in ['SpacePin','DualRelay','DualWatch','DualAudit','TabProbe','MarkKey','ColdWindowService','SpaceTrace','DualLife']:
    assert "Class descriptor  : 'Ltop/niunaijun/blackbox/"+name+";'" in dump,name
for word in ["registration_permission_ok","registration_permission_denied","registration_lookup",
             "registration_provider_unverified","token_route_ready","token_no_match","token_prepared",
             "token_queued","registration_profile_blocked","back_rearmed","back_unconfirmed","warm_serial","warm_slow","Host at export","background_300s_late","background_90s_late","back_yielded","resume_delegate_restored","target_seen_before_input","prepare_rejected","local_session","relay_session","bring_front","observe_begin","start_activity","Update file now","Previous file write","exit_timeout","exit_proved","owner_stopped","rebuild_blocked","android.intent.action.CREATE_DOCUMENT","android.intent.action.SENDTO","muse-diagnostics","tracking_rechecked","tracking_paused","previous_guest_live","cancel_requested","clear_requested","Notification checks","notification-checks-v1","cancelAllNotifications","bind_timeout","retry_pending","submit_failed","channel_blocked","app_blocked","retries_exhausted","msn1:"]:
    assert word.encode() in dex,word
print("PASS notification routing, retry and diagnostics markers in release DEX")
for word in ['assigned_row','assigned_loading','node_resume', 'node_at_commit', 'node_id_lost', 'node_id_replaced', 'node_unassigned', 'node_state'] + ['scan_callback_changed','credentials_unavailable','not_task_root','node_window_changed','link_refused','endpoint_changed','attach_timeout','attach_changed','callback_changed','callback_missing','event=first_attach_guard','begin_pending','scan_pending','early_focus_loss','early_input','guard_timeout','grant_changed','incomplete_tags','superseded','stop_confirmed','row_grew','tags_pending','Export diagnostics','Auto export','Stop sync','android.intent.action.CREATE_DOCUMENT','android.intent.action.SENDTO','Muse-Space-diagnostics.txt','muse-diagnostics','exit_proved','owner_stopped','exit_timeout','rebuild_blocked','warm_recheck','exitChallenge','event=task_finished','event=task_recovered','entry_preselected','entry_existing','entry_parked','back_preselected','idle_recheck','entry_revealed','back_restored','back_selected','back_parked','back_refused','back_changed','back_disarmed','link_ready_probe','registerOnBackInvokedCallback','unregisterOnBackInvokedCallback','moveTaskToBack','getOverlay','repairTicket','repairOwner','com.local.musespace.FIRST.v1','Reset shortcut','space-restore-v1-', 'Clear records','Remember and open','Open only, don’t ask again','ms-space-','No Space shortcuts found for this profile.', 'Clear shortcut records for this profile?', 'Ready to retry on the next tap', 'Could not verify ','com.local.musespace.ADD.v1.', 'com.local.musespace.RESTORE.', 'mt3-', 'guest_lifecycle','resume_delegate_late','resume_other_callback','shortcuts','getTaskForActivity','hatch-space-tab-','prepareDualTask','setDualLink','getDualLink','requestPinShortcut','updateShortcuts','moveToFront']:
    assert word.encode() in dex,word
for word in ['一键修复快捷方式','没有找到这个分身的 Space 图标','清除这个分身的快捷方式记录','帮助页查看状态','记住并打开','仅打开，以后不再询问','目标页未就绪，按 Home','页面未能恢复，按 Home','旧版 A/B 设置','设置这个 Space 图标','确认绑定 A · 添加或更新图标','管理图标与恢复','接入旧版 Muse 图标','为刚才的其他 Space 开启恢复','A/B 已占用或待修复','com.local.musespace.spacetrace','space-trace.txt','showTrace','Space 启动诊断']:
    assert word.encode() not in dex,word
print('PASS R8 class names, release routing, consent, revocation and no diagnostic target')

help_block, = [b for b in re.split(r'^      E: ',xml,flags=re.M) if '"'+ns+'HelpActivity"' in b]
assert re.search(r'android:exported\(.*?\)=\(type 0x12\)0x0\b',help_block)
assert 'intent-filter' not in help_block
resources=run('aapt','dump','--values','resources',apk)
for item in ['string/help_version','string/help_title','string/help_repo_url','layout/activity_help',
             'id/main_help','id/version','id/repository','https://github.com/leojinliu/muse-space']:
    assert item in resources,item
for old in ['id/shortcut_result','string/help_steps','string/help_shortcuts','string/help_source']:
    assert old not in resources,old
# R8 shortens the file names and aapt may generate a second API-specific layout.
layouts=re.findall(r':layout/activity_help: t=.*\n\s*\(string\d+\) "(res/[^"]+\.xml)"',resources)
assert layouts
for path in set(layouts):
    layout=run('aapt','dump','xmltree',apk,path)
    assert layout.count('E: TextView ')==2 and 'E: include ' in layout,path
    for field in ('version','repository'):
        field_id=re.search(r'spec resource (0x[0-9a-f]+) .*:id/'+field+r':',resources).group(1)
        assert field_id in layout,field
print('PASS private Help page with only version and repository link, English Reset shortcut flow')

for word in ("SIGKILL","SIGABRT","share-checks-v1","system_call","system_accepted","sender_paused",
             "sender_resumed","container_kill_profile","container_kill_package","container_kill_attach",
             "container_kill_cleanup","_ms_process_number","catch-up","diagnostics-write-failed"):
    assert word.encode() in dex,word
print("PASS exit, host stop, share stage and export recovery markers in release DEX")

for word in ("notification-guest-v1","app_check_off","push_receiver","notify_called","caller_guest_fixed","caller_host","host_tag_changed","denied_caller",
             "denied_uri","denied_attribution","grants_outer","native_unavailable",
             "native_container","cold_settling","cold_recheck","selection_pending",
             "selection_returned","diagnostics-verified","Reconnect file","rwt"):
    assert word.encode() in dex,word
print("PASS share, gate, native summary and document verification in release DEX")

for word in ("cold_root","cold_query","cold_walk","cold_compare","cold_refresh_tag","cold_validate",
             "native_main_thread","native_worker_thread","push_queued","push_bind","push_bound","push_aux_ready",
             "push_receiver_return","push_dynamic","push_receiver_error","route_main","route_aux","gms_absent"):
    assert word.encode() in dex,word
print("PASS receiver, process and guarded first document markers in release DEX")

for word in ("tracking_recheck_input","text_preview_removed","text_grants_removed","share_original",
             "push_profile_blocked","background_15s","background_90s","background_delayed",
             "gms_live","gms_not_running","gms_started","gms_ended","_B_|_push_dynamic_only_"):
    assert word.encode() in dex,word
print("PASS interrupted document, text chooser, background samples and push isolation markers")

for word in ("handoff_checked","handoff_rejected","handoffTag","handoffLife","gms_sample_live",
             "gms_sample_idle","registration_bind_ok","registration_response","registration_bind_refused",
             "com.google.android.apps.docs.storage","Upload not confirmed"):
    assert word.encode() in dex,word
print("PASS verified session handoff, registration, delayed GMS samples and Drive delivery labels")
