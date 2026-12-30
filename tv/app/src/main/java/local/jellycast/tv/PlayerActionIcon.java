package local.jellycast.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class PlayerActionIcon extends Drawable {
    static final class SkipLabel extends Drawable {
        private final String text;
        private final int width, height;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SkipLabel(String text, int width, int height, int textSize) {
            this.text = text;
            this.width = width;
            this.height = height;
            paint.setColor(android.graphics.Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(TvTheme.MEDIUM);
            paint.setTextSize(textSize);
        }

        @Override public void draw(Canvas canvas) {
            canvas.drawText(text, getBounds().exactCenterX(),
                getBounds().exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint);
        }

        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final int CHANNEL_LIST = 11;
    static final int SERVER = 12;
    static final int FAVOURITE = 13;
    static final int DOWN = 14;
    static final int TOMATO = 15;

    private final int icon;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    PlayerActionIcon(int icon, int size) {
        this.icon = icon;
        setBounds(0, 0, size, size);
        paint.setColor(android.graphics.Color.WHITE);
        paint.setShadowLayer(1.4f, 0, 1, 0xd0000000);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        switch (icon) {
            case 0:
                canvas.drawArc(5, 5, 21, 21, 222, 310, false, paint);
                line(canvas, 4, 5, 4, 11, 10, 11);
                break;
            case 1:
                canvas.drawRoundRect(3, 5, 21, 18, 2, 2, paint);
                line(canvas, 8, 21, 16, 21);
                line(canvas, 7, 13, 10, 10, 13, 13, 17, 9);
                break;
            case 2:
                canvas.drawCircle(12, 12, 2, paint);
                canvas.drawArc(5, 5, 19, 19, -52, 104, false, paint);
                canvas.drawArc(5, 5, 19, 19, 128, 104, false, paint);
                canvas.drawArc(2, 2, 22, 22, -54, 108, false, paint);
                canvas.drawArc(2, 2, 22, 22, 126, 108, false, paint);
                break;
            case 3:
                line(canvas, 3, 9, 7, 9, 12, 5, 12, 19, 7, 15, 3, 15, 3, 9);
                canvas.drawArc(8, 5, 22, 19, -50, 100, false, paint);
                break;
            case 4:
                canvas.drawCircle(12, 12, 9, paint);
                line(canvas, 12, 7, 12, 12, 16, 14);
                break;
            case 6:
                canvas.drawRoundRect(2, 5, 22, 19, 3, 3, paint);
                line(canvas, 10, 8, 16, 12, 10, 16, 10, 8);
                break;
            case 7:
                canvas.drawRoundRect(3, 5, 21, 21, 2, 2, paint);
                line(canvas, 3, 10, 21, 10);
                line(canvas, 7, 3, 7, 7);
                line(canvas, 17, 3, 17, 7);
                line(canvas, 7, 15, 16, 15);
                break;
            case 8:
                canvas.drawCircle(12, 12, 9, paint);
                line(canvas, 12, 7, 12, 17);
                line(canvas, 7, 12, 17, 12);
                break;
            case 9:
                canvas.drawCircle(12, 12, 7, paint);
                canvas.drawCircle(12, 12, 2, paint);
                for (int spoke = 0; spoke < 8; spoke++) {
                    canvas.save();
                    canvas.rotate(spoke * 45, 12, 12);
                    line(canvas, 12, 3, 12, 5);
                    canvas.restore();
                }
                break;
            case 10:
                line(canvas, 5, 5, 16, 12, 5, 19, 5, 5);
                line(canvas, 19, 5, 19, 19);
                break;
            case CHANNEL_LIST:
                for (int y = 6; y <= 18; y += 6) {
                    canvas.drawCircle(5, y, 0.8f, paint);
                    line(canvas, 10, y, 21, y);
                }
                break;
            case SERVER:
                canvas.drawRoundRect(3, 4, 21, 10, 2, 2, paint);
                canvas.drawRoundRect(3, 14, 21, 20, 2, 2, paint);
                line(canvas, 7, 7, 9, 7);
                line(canvas, 7, 17, 9, 17);
                break;
            case FAVOURITE:
                line(canvas, 12, 3, 15, 9, 22, 10, 17, 15, 18, 22, 12, 19,
                    6, 22, 7, 15, 2, 10, 9, 9, 12, 3);
                break;
            case TOMATO:
                canvas.drawOval(3, 8, 21, 21, paint);
                line(canvas, 12, 11, 8, 6, 12, 8, 15, 4);
                line(canvas, 12, 8, 17, 7, 14, 11);
                break;
            case DOWN:
                line(canvas, 5, 9, 12, 16, 19, 9);
                break;
            default:
                for (int x = 5; x <= 19; x += 7) canvas.drawCircle(x, 12, 1, paint);
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
