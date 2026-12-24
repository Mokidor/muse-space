package top.niunaijun.blackbox;

import android.content.ClipData;
import android.content.Intent;
import android.os.Build;

/** A text link does not need to export a private thumbnail. Never open the
 * content URI, transfer its permissions, stringify the text or retry a send.
 * ShareLaunch has already verified the implicit plain-text Muse chooser. */
final class TextChooser {
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int OTHER = Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;

    private static boolean simpleClip(ClipData clip) {
        if (clip == null) return true;
        if (clip.getItemCount() != 1) return false;
        ClipData.Item item = clip.getItemAt(0);
        return item.getIntent() == null && item.getUri() != null &&
                "content".equals(item.getUri().getScheme()) && item.getText() == null &&
                item.getHtmlText() == null;
    }

    static Intent withoutPreview(Intent chooser) {
        if (Build.VERSION.SDK_INT < 34) return chooser;
        try {
            Intent send = (Intent) chooser.getParcelableExtra(Intent.EXTRA_INTENT);
            if (send == null || chooser.hasExtra(Intent.EXTRA_STREAM) ||
                    chooser.hasExtra(Intent.EXTRA_INITIAL_INTENTS) ||
                    chooser.hasExtra(Intent.EXTRA_ALTERNATE_INTENTS) ||
                    chooser.hasExtra(Intent.EXTRA_REPLACEMENT_EXTRAS) ||
                    send.hasExtra(Intent.EXTRA_STREAM) || send.hasExtra(Intent.EXTRA_INTENT)) return chooser;
            int flags = chooser.getFlags() | send.getFlags();
            if ((flags & READ) == 0 || (flags & OTHER) != 0 ||
                    !simpleClip(chooser.getClipData()) || !simpleClip(send.getClipData())) return chooser;
            if (chooser.getClipData() != null && send.getClipData() != null &&
                    !chooser.getClipData().getItemAt(0).getUri().equals(
                            send.getClipData().getItemAt(0).getUri())) return chooser;
            CharSequence text = send.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text == null || text.length() == 0) return chooser;

            // Work only on copies at the final system call. Preserve the
            // original EXTRA_TEXT, subject, exclusions, callback and task flags.
            Intent inner = new Intent(send);
            inner.setClipData(null);
            inner.removeFlags(READ);
            Intent outer = new Intent(chooser);
            outer.putExtra(Intent.EXTRA_INTENT,inner);
            outer.setClipData(null);
            outer.removeFlags(READ);
            return outer;
        } catch (RuntimeException | LinkageError malformed) {
            return chooser;
        }
    }
}
