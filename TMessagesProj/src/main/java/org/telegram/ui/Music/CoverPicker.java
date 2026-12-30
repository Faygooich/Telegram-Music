package org.telegram.ui.Music;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.BaseFragment;

import java.io.File;
import java.io.FileOutputStream;

/** Musigram: takes a picture from the phone for a cover, with the chooser of the system: it needs no access to the photos. */
public final class CoverPicker {

    private static final int REQUEST = 4402;
    /** The server does not take photos of chats smaller than 160. */
    private static final int MIN = 320, MAX = 1280;

    private static Utilities.Callback<File> waiting;

    private CoverPicker() {}

    /** @param done gets a square picture; does not run when nothing was chosen */
    static void pick(BaseFragment fragment, Utilities.Callback<File> done) {
        waiting = done;
        try {
            final Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            fragment.startActivityForResult(intent, REQUEST);
        } catch (Exception e) {
            FileLog.e(e);
            waiting = null;
            sayFailed();
        }
    }

    /** The screens give the results of other apps here. */
    public static boolean onResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST) {
            return false;
        }
        final Utilities.Callback<File> done = waiting;
        waiting = null;
        if (done == null || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return true;
        }
        final Uri uri = data.getData();
        Utilities.globalQueue.postRunnable(() -> {
            final File file = prepare(uri);
            AndroidUtilities.runOnUIThread(() -> {
                if (file == null) {
                    sayFailed();
                } else {
                    done.run(file);
                }
            });
        });
        return true;
    }

    static void sayFailed() {
        Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.MusigramCoverFailed), Toast.LENGTH_SHORT).show();
    }

    /** The middle of the picture as a square. */
    private static File prepare(Uri uri) {
        try {
            // by the smaller side: a long picture loses its ends anyway
            final Bitmap picture = ImageLoader.loadBitmap(null, uri, MAX, MAX, false);
            if (picture == null) {
                return null;
            }
            final int side = Math.min(picture.getWidth(), picture.getHeight());
            final int size = Math.max(MIN, Math.min(MAX, side));
            final int left = (picture.getWidth() - side) / 2, top = (picture.getHeight() - side) / 2;
            final Bitmap square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(square);
            canvas.drawColor(0xFFFFFFFF); // under a transparent one
            canvas.drawBitmap(picture, new Rect(left, top, left + side, top + side), new Rect(0, 0, size, size), new Paint(Paint.FILTER_BITMAP_FLAG));
            final File directory = new File(ApplicationLoader.applicationContext.getCacheDir(), "musigram_picked");
            directory.mkdirs();
            final File file = new File(directory, System.currentTimeMillis() + ".jpg"); // a new name every time: pictures are remembered by their names
            try (FileOutputStream stream = new FileOutputStream(file)) {
                square.compress(Bitmap.CompressFormat.JPEG, 90, stream);
            }
            picture.recycle();
            square.recycle();
            return file;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }
}
