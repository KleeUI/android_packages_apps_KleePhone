package org.kleeui.phone;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

final class PhoneIcon {
    private PhoneIcon() {}

    static void draw(Canvas canvas, String name, RectF bounds, int color) {
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStrokeWidth(1.7f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        Path path = new Path();
        switch (name) {
            case "phone":
                path.moveTo(4, 2.6f);
                path.cubicTo(5.6f, 1, 7.2f, 2.3f, 8.1f, 3.8f);
                path.lineTo(10.2f, 7.1f);
                path.quadTo(11, 8.3f, 8.2f, 10.3f);
                path.quadTo(10.1f, 14, 13.8f, 15.8f);
                path.quadTo(15.8f, 13.1f, 17.1f, 13.8f);
                path.lineTo(21, 16.6f);
                path.quadTo(23.6f, 18.3f, 21, 21);
                path.cubicTo(17.5f, 24.7f, 9.9f, 20, 6, 16);
                path.cubicTo(2, 12, .4f, 6.2f, 4, 2.6f);
                canvas.drawPath(path, paint);
                break;
            case "contacts":
                canvas.drawCircle(10, 7.4f, 4.1f, paint);
                canvas.drawOval(3, 12, 17, 22, paint);
                paint.setAlpha((paint.getAlpha() * 2) / 3);
                canvas.drawArc(11, 3, 20, 11, -60, 124, false, paint);
                canvas.drawArc(12, 11, 23, 21, -84, 168, false, paint);
                break;
            case "star":
            case "star_outline":
                for (int i = 0; i < 10; i++) {
                    double angle = -Math.PI / 2 + i * Math.PI / 5;
                    float radius = i % 2 == 0 ? 10.8f : 4.9f;
                    float x = 12 + (float) Math.cos(angle) * radius;
                    float y = 12 + (float) Math.sin(angle) * radius;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                if (name.equals("star_outline")) paint.setStyle(Paint.Style.STROKE);
                canvas.drawPath(path, paint);
                break;
            case "menu":
                for (int x : new int[]{7, 17}) {
                    for (int y : new int[]{7, 17}) canvas.drawCircle(x, y, 1.45f, paint);
                }
                break;
            case "keypad":
                for (int i = 0; i < 9; i++) {
                    canvas.drawCircle(6 + 6 * (i % 3), 4 + 6 * (i / 3), 1.65f, paint);
                }
                canvas.drawCircle(12, 22, 1.65f, paint);
                break;
            case "backspace":
                path.moveTo(3, 12);
                path.lineTo(8, 6);
                path.lineTo(21, 6);
                path.lineTo(21, 18);
                path.lineTo(8, 18);
                path.close();
                canvas.drawPath(path, paint);
                paint.setColor(0xff22262a);
                canvas.drawLine(12, 9, 17, 15, paint);
                canvas.drawLine(17, 9, 12, 15, paint);
                break;
            case "add":
                canvas.drawLine(5, 12, 19, 12, paint);
                canvas.drawLine(12, 5, 12, 19, paint);
                break;
            case "back":
                canvas.drawLine(15.5f, 4.5f, 8, 12, paint);
                canvas.drawLine(8, 12, 15.5f, 19.5f, paint);
                break;
            case "search":
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(10, 10, 5.8f, paint);
                canvas.drawLine(14.5f, 14.5f, 20, 20, paint);
                break;
            case "detail":
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(12, 12, 9.7f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12, 7.4f, 1, paint);
                canvas.drawLine(12, 10.6f, 12, 17, paint);
                break;
            case "edit":
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRoundRect(3, 5, 19, 21, 3, 3, paint);
                canvas.drawLine(9, 15, 21, 3, paint);
                break;
            case "message":
                canvas.drawRoundRect(2, 3, 22, 18.5f, 6, 6, paint);
                path.moveTo(6, 16);
                path.lineTo(5, 22);
                path.lineTo(12, 17);
                path.close();
                canvas.drawPath(path, paint);
                break;
            case "video":
                canvas.drawRoundRect(2, 5, 15, 19, 3, 3, paint);
                path.moveTo(15, 10);
                path.lineTo(22, 6);
                path.lineTo(22, 18);
                path.lineTo(15, 14);
                path.close();
                canvas.drawPath(path, paint);
                break;
            default:
                canvas.drawCircle(12, 7.7f, 4.5f, paint);
                canvas.drawOval(4, 13, 20, 23, paint);
        }
        canvas.restore();
    }
}
