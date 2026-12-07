package com.badshun.notifylink;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.ImageView;

final class VivoRecentsScreenshot extends ImageView {
    enum Step {
        CARD(R.drawable.vivo_recents_card, "找到卡片", "按住 NotifyLink 卡片向下滑即可锁定。也可以点应用名称旁的小三角。"),
        MENU(R.drawable.vivo_recents_menu, "点击锁定", "使用小三角打开菜单后，点击第一项「锁定」。"),
        LOCKED(R.drawable.vivo_recents_locked, "确认锁标", "应用名称右侧出现小锁，表示已锁定。");

        final int drawable;
        final String title;
        final String instruction;

        Step(int drawable, String title, String instruction) {
            this.drawable = drawable;
            this.title = title;
            this.instruction = instruction;
        }
    }

    private static final float IMAGE_WIDTH = 1216f;
    private static final float IMAGE_HEIGHT = 2640f;
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path marks = new Path();

    VivoRecentsScreenshot(Context context, Step step, boolean thumbnail) {
        super(context);
        setScaleType(ScaleType.FIT_CENTER);
        setAdjustViewBounds(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = thumbnail ? 2 : 1;
        setImageBitmap(BitmapFactory.decodeResource(context.getResources(), step.drawable, options));

        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeCap(Paint.Cap.ROUND);
        outline.setStrokeJoin(Paint.Join.ROUND);
        switch (step) {
            case CARD -> {
                marks.addRoundRect(601, 300, 670, 363, 15, 15, Path.Direction.CW);
                marks.addCircle(938, 883, 26, Path.Direction.CW);
                marks.moveTo(938, 909);
                marks.lineTo(938, 1231);
                marks.moveTo(909, 1202);
                marks.lineTo(938, 1231);
                marks.lineTo(967, 1202);
            }
            case MENU -> marks.addRoundRect(215, 441, 705, 564, 21, 21, Path.Direction.CW);
            case LOCKED -> marks.addRoundRect(655, 295, 720, 367, 15, 15, Path.Direction.CW);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth() / IMAGE_WIDTH, getHeight() / IMAGE_HEIGHT);
        canvas.save();
        canvas.translate((getWidth() - IMAGE_WIDTH * scale) / 2, (getHeight() - IMAGE_HEIGHT * scale) / 2);
        canvas.scale(scale, scale);
        outline.setColor(0xDD1C252D);
        outline.setStrokeWidth(16f);
        canvas.drawPath(marks, outline);
        outline.setColor(0xFFFFD34F);
        outline.setStrokeWidth(9f);
        canvas.drawPath(marks, outline);
        canvas.restore();
    }
}
