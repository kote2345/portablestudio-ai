package com.acestep.mobile;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared result row, used before and after generation. */
final class TrackOutput extends LinearLayout {
    private final TextView save;
    static TrackOutput addTo(LinearLayout host, WavePlayer player, int index, int count) {
        Context context = host.getContext();
        if (count > 1) {
            TextView title = new TextView(context);
            title.setText(UiText.pick(context, "Трек ", "Track ") + (index + 1));
            title.setTextColor(StudioUi.MUTED);
            title.setPadding(0, StudioUi.dp(context, 8), 0, StudioUi.dp(context, 4));
            host.addView(title);
        }
        TrackOutput row = new TrackOutput(context, player);
        host.addView(row,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT));
        return row;
    }
    TrackOutput(Context context, WavePlayer player) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        addView(player, new LayoutParams(0, -2, 1));
        save = new TextView(context);
        save.setText("↓"); save.setTextSize(22); save.setGravity(Gravity.CENTER);
        save.setTextColor(StudioUi.MUTED);
        save.setBackground(StudioUi.surface(context, StudioUi.PANEL, 16, true));
        save.setContentDescription(UiText.pick(context, "Сохранить в Downloads", "Save to Downloads"));
        LayoutParams params = new LayoutParams(StudioUi.dp(context, 56), -1);
        params.leftMargin = StudioUi.dp(context, 8);
        addView(save, params);
        setExport(null);
    }
    void setExport(Runnable action) {
        save.setEnabled(action != null);
        save.setAlpha(action == null ? .35f : 1f);
        save.setOnClickListener(action == null ? null : v -> action.run());
    }
}
