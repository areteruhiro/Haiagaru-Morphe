package app.morphe.extension.chmate;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class ImgurUploadQuality implements AutoCloseable {
    static final String KEY = "imgurJpegQuality";
    static final String ASK = "askImgurJpegQuality";
    static final String[] LABELS = {"標準（追加圧縮なし）", "高画質（90%）", "標準画質（75%）", "容量優先（55%）"};
    private static final int[] VALUES = {0, 90, 75, 55};
    final Object[] arguments;
    private final File temporary;

    static int selected(Context context) {
        return Math.max(0, Math.min(VALUES.length - 1, FeatureSwitches.prefs(context).getInt(KEY, 0)));
    }

    static ImgurUploadQuality prepare(Object[] input) throws IOException {
        Context app = Haiagaru.applicationContextForExtension();
        if (app == null || input == null) return new ImgurUploadQuality(input, null);
        int choice = selected(app);
        boolean ask = FeatureSwitches.prefs(app).getBoolean(ASK, false);
        if (choice == 0 && !ask) return new ImgurUploadQuality(input, null);
        int index = -1;
        for (int i = 0; i < input.length; i++) {
            if (!(input[i] instanceof File)) continue;
            if (index != -1) return new ImgurUploadQuality(input, null);
            index = i;
        }
        if (index < 0) return new ImgurUploadQuality(input, null);
        File original = (File) input[index];
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(original.getPath(), bounds);
        // JPEG only. Animated images, transparency and videos retain their format.
        if (!"image/jpeg".equals(bounds.outMimeType) || bounds.outWidth <= 0 || bounds.outHeight <= 0
                || (long) bounds.outWidth * bounds.outHeight > 24_000_000L)
            return new ImgurUploadQuality(input, null);
        int quality = VALUES[ask ? MediaUploadHosts.askImgurQuality(choice) : choice];
        if (quality == 0) return new ImgurUploadQuality(input, null);
        Bitmap image = BitmapFactory.decodeFile(original.getPath());
        if (image == null) throw new IOException("JPEG画像を読み込めませんでした");
        File output = null;
        boolean keep = false;
        try {
            output = File.createTempFile("haiagaru-imgur-", ".jpg", app.getCacheDir());
            try (FileOutputStream stream = new FileOutputStream(output)) {
                if (!image.compress(Bitmap.CompressFormat.JPEG, quality, stream))
                    throw new IOException("JPEG画質を変更できませんでした");
            }
            // Bitmap encoding drops the EXIF orientation. Copy it so rotated images stay upright.
            android.media.ExifInterface source =
                    new android.media.ExifInterface(original.getPath());
            int orientation = source.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            if (orientation > 1 && orientation <= 8) {
                android.media.ExifInterface target =
                        new android.media.ExifInterface(output.getPath());
                target.setAttribute(android.media.ExifInterface.TAG_ORIENTATION, Integer.toString(orientation));
                target.saveAttributes();
            }
            Object[] args = input.clone();
            args[index] = output;
            keep = true;
            return new ImgurUploadQuality(args, output);
        } finally {
            image.recycle();
            if (!keep && output != null) output.delete();
        }
    }

    private ImgurUploadQuality(Object[] arguments, File temporary) {
        this.arguments = arguments;
        this.temporary = temporary;
    }

    @Override public void close() {
        if (temporary != null) temporary.delete();
    }
}
