package com.acestep.mobile;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.*;
import android.widget.*;

final class StudioUi {
    static final int BG = Color.rgb(16,16,27), PANEL = Color.rgb(27,26,42),
        BORDER = Color.rgb(65,60,85), MUTED = Color.rgb(174,169,191), ACCENT = Color.rgb(119,82,220);
    static final int PAGE_BG=Color.rgb(12,12,20), CARD_BG=Color.rgb(24,24,37),
        PAGE_TEXT=Color.rgb(245,243,255), PAGE_MUTED=Color.rgb(161,157,181), BRAND=Color.rgb(163,125,255);
    static int dp(Context c, float n) { return (int)(n*c.getResources().getDisplayMetrics().density+.5f); }
    static GradientDrawable surface(Context c, int color, int radius, boolean border) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color);
        d.setCornerRadius(dp(c,radius)); if (border) d.setStroke(dp(c,1), BORDER); return d;
    }
    static LinearLayout brand(Context context) {
        LinearLayout row=new LinearLayout(context);row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        ImageView icon=new ImageView(context);icon.setImageResource(R.drawable.portable_icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconParams=new LinearLayout.LayoutParams(dp(context,38),dp(context,38));
        iconParams.rightMargin=dp(context,10);row.addView(icon,iconParams);
        TextView view=new TextView(context);
        view.setText("PortableStudio AI");view.setTextSize(19);view.setTextColor(PAGE_TEXT);
        view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        view.setLetterSpacing(0.015f);view.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(view);return row;
    }
    static void pagePadding(Context context,LinearLayout content) {
        content.setPadding(dp(context,20),dp(context,24),dp(context,20),dp(context,32));
    }
    static LinearLayout card(Context context) {
        LinearLayout card=new LinearLayout(context);card.setOrientation(LinearLayout.VERTICAL);
        int padding=dp(context,18);card.setPadding(padding,padding,padding,padding);
        card.setBackground(surface(context,CARD_BG,20,false));return card;
    }
    static void immersive(Window window) {
        // getDecorView creates the decor; PhoneWindow.getInsetsController()
        // can crash if called before setContentView on newer Android builds.
        View decor = window.getDecorView();
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else decor.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    static void tab(Context c, TextView view, boolean selected) {
        view.setTextSize(12); view.setGravity(Gravity.CENTER); view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setMinHeight(dp(c,56)); view.setPadding(dp(c,3),dp(c,8),dp(c,3),dp(c,8));
        view.setMaxLines(2); view.setTextColor(selected ? Color.WHITE : MUTED);
        view.setBackground(surface(c, selected ? ACCENT : PANEL,12,true));
    }
    static android.app.Dialog showPanel(Activity activity, String title, View body) {
        return showPanel(activity,title,body,null);
    }
    static android.app.Dialog showPanel(Activity activity, String title, View body, View footer) {
        android.app.Dialog dialog = new android.app.Dialog(activity);
        LinearLayout box = new LinearLayout(activity); box.setOrientation(1);
        box.setPadding(dp(activity,20),dp(activity,20),dp(activity,20),dp(activity,16));
        box.setBackground(surface(activity,PANEL,24,true));
        TextView heading = new TextView(activity); heading.setText(title); heading.setTextColor(Color.WHITE);
        heading.setTextSize(21); heading.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        heading.setPadding(0,0,0,dp(activity,16)); box.addView(heading);
        ScrollView scroll = new ScrollView(activity); scroll.setFillViewport(false); scroll.addView(body);
        box.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(footer!=null) {
            LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(-1,-2);fp.topMargin=dp(activity,12);
            box.addView(footer,fp);
        }
        TextView close = new TextView(activity); close.setText(UiText.pick(activity,"Закрыть","Close"));
        tab(activity,close,true); close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1,dp(activity,52)); cp.topMargin=dp(activity,12);
        box.addView(close,cp); dialog.setContentView(box);
        Window window=dialog.getWindow();
        if(window!=null) window.setBackgroundDrawableResource(android.R.color.transparent);
        dialog.show();
        if(window!=null) {
            window.setLayout((int)(activity.getResources().getDisplayMetrics().widthPixels*.94),
                (int)(activity.getResources().getDisplayMetrics().heightPixels*.83));
            immersive(window);
        }
        return dialog;
    }
}
