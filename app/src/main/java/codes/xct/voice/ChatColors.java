package codes.xct.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Chat text colors. Free Fire format: [B][C][RRGGBB]message (bold+color).
// Chosen color is remembered in SharedPreferences and shared via AppState.
// by ziko · Boss · XCT
public class ChatColors {
    public static final String[] HEX = {
            "00FFFF", "FF0000", "00FF00", "FFFF00", "FFD700",
            "FFA500", "FF00FF", "6E00FF", "FFFFFF", "CCFF00"
    };
    private static final Pattern TAG = Pattern.compile(
            "^(?:\\[[Bb]\\])?(?:\\[[Cc]\\])?\\[([0-9A-Fa-f]{6})\\]");

    public static String load(Context ctx) {
        String h = ctx.getSharedPreferences("xct", Context.MODE_PRIVATE)
                .getString("chat_color", "");
        AppState.chatColorHex = h == null ? "" : h;
        return AppState.chatColorHex;
    }

    public static void save(Context ctx, String hex) {
        AppState.chatColorHex = hex == null ? "" : hex;
        ctx.getSharedPreferences("xct", Context.MODE_PRIVATE).edit()
                .putString("chat_color", AppState.chatColorHex).apply();
    }

    // Prefix for outgoing message, "" when default/no color.
    public static String prefix() {
        String h = AppState.chatColorHex;
        return h == null || h.isEmpty() ? "" : "[B][C][" + h + "]";
    }

    // Render shared chat lines; a line starting with a color tag is shown
    // in that color (bold) with the tag stripped.
    public static CharSequence render(List<String> lines, String emptyText) {
        if (lines.isEmpty()) return emptyText;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        synchronized (lines) {
            for (String entry : lines) {
                if (sb.length() > 0) sb.append("\n\n");
                String[] parts = entry.split("\n", 2);
                sb.append(parts[0]);
                if (parts.length > 1) {
                    sb.append("\n");
                    appendColored(sb, parts[1]);
                }
            }
        }
        return sb;
    }

    private static void appendColored(SpannableStringBuilder sb, String msg) {
        Matcher m = TAG.matcher(msg);
        if (m.find()) {
            int start = sb.length();
            sb.append(msg.substring(m.end()));
            try {
                int color = Color.parseColor("#" + m.group(1));
                sb.setSpan(new ForegroundColorSpan(color), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (Exception ignored) {}
        } else {
            sb.append(msg);
        }
    }

    // Small palette row: default (∅) + 10 round color dots.
    public static LinearLayout palette(Context ctx, Runnable onPicked) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 14, 0, 2);

        TextView none = dot(ctx, Color.parseColor("#161616"));
        none.setText("∅");
        none.setTextColor(Color.GRAY);
        none.setTextSize(15);
        mark(none, AppState.chatColorHex.isEmpty());
        none.setOnClickListener(v -> { save(ctx, ""); refresh(row); onPicked.run(); });
        row.addView(none, dotLp(0));

        for (String hex : HEX) {
            TextView d = dot(ctx, Color.parseColor("#" + hex));
            d.setTag(hex);
            mark(d, hex.equals(AppState.chatColorHex));
            d.setOnClickListener(v -> { save(ctx, hex); refresh(row); onPicked.run(); });
            row.addView(d, dotLp(10));
        }
        return row;
    }

    private static LinearLayout.LayoutParams dotLp(int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 76, 1);
        p.setMargins(left, 0, 0, 0);
        return p;
    }

    private static TextView dot(Context ctx, int color) {
        TextView d = new TextView(ctx);
        d.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        d.setBackground(g);
        return d;
    }

    private static void mark(TextView d, boolean selected) {
        GradientDrawable g = (GradientDrawable) d.getBackground();
        if (selected) g.setStroke(6, Color.parseColor("#E52B3A"));
        else g.setStroke(2, Color.parseColor("#444444"));
    }

    private static void refresh(LinearLayout row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView d = (TextView) row.getChildAt(i);
            Object tag = d.getTag();
            mark(d, tag == null ? AppState.chatColorHex.isEmpty()
                    : tag.equals(AppState.chatColorHex));
        }
    }

    // Very small round color-wheel button; ring shows the chosen color.
    public static class Wheel extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] segments = {
                0xFFFF0000, 0xFFFFA500, 0xFFFFFF00, 0xFF00FF00,
                0xFF00FFFF, 0xFF0000FF, 0xFF6E00FF, 0xFFFF00FF
        };

        public Wheel(Context ctx) { super(ctx); setClickable(true); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f - 4;
            float cx = w / 2f, cy = h / 2f;
            RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
            float sweep = 360f / segments.length;
            for (int i = 0; i < segments.length; i++) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(segments[i]);
                c.drawArc(oval, i * sweep - 90, sweep + 1, true, paint);
            }
            paint.setColor(Color.parseColor("#0A0A0A"));
            c.drawCircle(cx, cy, r * 0.38f, paint);
            String hex = AppState.chatColorHex;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(7);
            paint.setColor(hex == null || hex.isEmpty()
                    ? Color.parseColor("#555555") : Color.parseColor("#" + hex));
            c.drawCircle(cx, cy, r - 3, paint);
        }
    }
}
