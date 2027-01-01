package cc.novoline.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * Draws the radar: a black square with a centre crosshair and one dot per
 * player. Dot colours follow the client's nametag colour rule.
 */
public class RadarView extends View {

    public static final class Dot {
        public final double dx;
        public final double dz;
        public final int color;

        public Dot(double dx, double dz, int color) {
            this.dx = dx;
            this.dz = dz;
            this.color = color;
        }
    }

    private final Paint background = new Paint();
    private final Paint grid = new Paint();
    private final Paint dotPaint = new Paint();

    private Dot[] dots = new Dot[0];
    private double range = 30.0; // world radius shown from the centre to the edge
    private float yaw = 0.0F;

    public RadarView(Context context) {
        super(context);
        init();
    }

    public RadarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        background.setColor(Color.BLACK);
        background.setStyle(Paint.Style.FILL);

        grid.setColor(0x66FFFFFF);
        grid.setStrokeWidth(1.5F);
        grid.setStyle(Paint.Style.STROKE);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setAntiAlias(true);
    }

    public void setDots(Dot[] dots, double range, float yaw) {
        this.dots = dots == null ? new Dot[0] : dots.clone();
        this.range = Double.isFinite(range) && range > 0.0 ? range : 30.0;
        this.yaw = Float.isFinite(yaw) ? yaw : 0.0F;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        final int size = Math.min(w, h);

        if (size <= 0) {
            return;
        }

        final float left = (w - size) / 2.0F;
        final float top = (h - size) / 2.0F;

        canvas.drawRect(left, top, left + size, top + size, background);

        final float cx = left + size / 2.0F;
        final float cy = top + size / 2.0F;
        canvas.drawLine(cx, top, cx, top + size, grid);
        canvas.drawLine(left, cy, left + size, cy, grid);

        final float radius = size / 2.0F;
        final double yawRad = Math.toRadians(-(yaw % 360.0F));
        canvas.save();
        canvas.clipRect(left, top, left + size, top + size);

        for (Dot dot : dots) {
            if (dot == null || !Double.isFinite(dot.dx) || !Double.isFinite(dot.dz)) {
                continue;
            }

            // Rotate the relative position by the player's yaw so "up" is the
            // direction the player is looking. The result is flipped 180° to
            // match the in-game Radar's orientation (yaw=0 faces +Z, which the
            // in-game radar draws at the top).
            final double rx = -(dot.dx * Math.cos(yawRad) - dot.dz * Math.sin(yawRad));
            final double rz = -(dot.dx * Math.sin(yawRad) + dot.dz * Math.cos(yawRad));

            final float mx = (float) (cx + rx / range * radius);
            final float my = (float) (cy + rz / range * radius);

            if (mx < left || mx > left + size || my < top || my > top + size) {
                continue;
            }

            dotPaint.setColor(dot.color);
            canvas.drawCircle(mx, my, 4.0F, dotPaint);
        }

        canvas.restore();
    }
}
