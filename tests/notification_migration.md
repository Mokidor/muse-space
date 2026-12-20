# Legacy notification group preference regression

Run from the repository root (Python 3 and Java 21 JDK):

```sh
python3 tests/notification_migration.py
```

The runner compiles the **shipping** `BNotificationManagerService.java` and
`NotificationRecord.java`, not extracted or rewritten methods. Test-only Android,
AIDL and project-dependency doubles are generated in a temporary directory, then
removed. No SDK, network, keys, device, production settings or build defaults are
changed. There are 29 separately named test cases, each containing one or more
assertions. The harness is committed in this repository.

## Why retain the legacy group

Android's group block is independent of channel importance. Creating a new group
with the same label does not transfer that choice. There is no public app API to
write a group's user-controlled blocked state. Merely setting a new channel to
`IMPORTANCE_NONE` is not equivalent: Android 9/12 can raise a first foreground
service channel to LOW. Retaining the actual existing group avoids both problems
and lets a later user block/unblock in Android settings apply normally.

- [NotificationChannelGroup.isBlocked](https://developer.android.com/reference/android/app/NotificationChannelGroup#isBlocked())
- [Android 12 NotificationManagerService](https://android.googlesource.com/platform/frameworks/base/+/android-12.0.0_r1/services/core/java/com/android/server/notification/NotificationManagerService.java) (`isFgServiceShown` branch)
- [Android PreferencesHelper](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/PreferencesHelper.java) (existing channel registration only lowers importance)

The new channel ID remains package-scoped. Only upgraded channels retain their
old group association; brand-new channels/groups keep the existing scoped scheme.
Legacy group membership was already shared, so its user toggle continues to
apply to all channels still referencing it. Deleting a virtual group's members
removes only that caller's scoped channels, not the shared legacy group/channel
or another package/user's members. Channel enumeration exposes the retained group.

Missing groups are **not recreated** because their former blocked state is
unknown. If migration cannot be persisted, registration is deferred and posting
uses the existing legacy channel ID. That channel remains under Android's own
rules. No ungrouped HIGH/LOW replacement channel is made for that failure.

## Coverage and limits

The four real service entry points (`getNotificationChannel`,
`createNotificationChannel`, `enqueueNotificationWithTag`,
`ensureForegroundChannel`) are exercised, including failure injection, Parcelable
copy failure, field-copy retry, missing/unknown group, no-group/new-install
controls, API 26, cold restart, subsequent user toggles, and package/user-isolated
group cleanup. The notification manager double models group blocking, group
immutability, non-increasing app importance updates and first-FGS importance
promotion. It does **not** run Android's notification service or `startForeground`.

This is a deterministic JVM regression suite, **not** an APK build, emulator or
physical-device verification. Android/vendor implementation behavior, AIDL IPC,
real Parcelable encoding, permissions, service lifecycle and settings UI still
require device integration testing. Existing scoped channels created before this
fix are deliberately not rewritten: their current settings may reflect later
user choices, and Android does not allow moving an already-grouped channel.

For a red/green check, the runner also accepts `--service-source /path/to/old.java`.
The unmodified upstream `000b3d11866b9f917f7607d58327177943a43d31` fails the first
blocked-group regression; the patched source passes all 29 cases.
