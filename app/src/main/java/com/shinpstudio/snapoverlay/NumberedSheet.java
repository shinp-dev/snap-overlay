package com.shinpstudio.snapoverlay;

import android.content.ContentResolver;
import android.graphics.*;
import android.net.Uri;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

final class NumberedSheet {
    private NumberedSheet() {}

    static Bitmap render(ContentResolver resolver, List<Uri> shots) throws IOException {
        int[] widths = new int[shots.size()], heights = new int[shots.size()];
        for (int i = 0; i < shots.size(); i++) {
            BitmapFactory.Options dimensions = new BitmapFactory.Options();
            dimensions.inJustDecodeBounds = true;
            decode(resolver, shots.get(i), dimensions);
            widths[i] = dimensions.outWidth;
            heights[i] = dimensions.outHeight;
            if (widths[i] < 1 || heights[i] < 1) throw new IOException("手順 " + (i + 1) + " の画像を読み込めません");
        }
        NumberedLayout layout = new NumberedLayout(widths, heights);
        Bitmap output = Bitmap.createBitmap(NumberedLayout.WIDTH, layout.height, Bitmap.Config.ARGB_8888);
        boolean completed = false;
        try {
            Canvas canvas = new Canvas(output);
            canvas.drawColor(0xfff3f6f5);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            paint.setTextSize(18);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            int y = NumberedLayout.PAD;
            for (int i = 0; i < shots.size(); i++) {
                paint.setColor(0xff254241);
                canvas.drawCircle(34, y + 18, 16, paint);
                paint.setColor(Color.WHITE);
                canvas.drawText(Integer.toString(i + 1), 34, y + 18 - (paint.ascent() + paint.descent()) / 2, paint);
                y += NumberedLayout.HEADER;
                int left = (NumberedLayout.WIDTH - layout.widths[i]) / 2;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 1;
                while (widths[i] / (options.inSampleSize * 2) >= layout.widths[i]
                    && heights[i] / (options.inSampleSize * 2) >= layout.heights[i]) options.inSampleSize *= 2;
                Bitmap frame = decode(resolver, shots.get(i), options);
                if (frame == null) throw new IOException("手順 " + (i + 1) + " の画像を読み込めません");
                try {
                    canvas.drawBitmap(frame, null,
                        new Rect(left, y, left + layout.widths[i], y + layout.heights[i]), paint);
                } finally {
                    frame.recycle();
                }
                y += layout.heights[i];
            }
            completed = true;
            return output;
        } finally {
            if (!completed) output.recycle();
        }
    }

    private static Bitmap decode(ContentResolver resolver, Uri uri, BitmapFactory.Options options) throws IOException {
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("画像を開けません");
            return BitmapFactory.decodeStream(input, null, options);
        }
    }
}
