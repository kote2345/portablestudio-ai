package com.acestep.mobile;

import android.graphics.Color;
import android.widget.*;
import java.io.File;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Shared model rows and actions; families supply only their catalog/filter. */
final class EngineModelPicker {
    static void show(MainActivity host,String title,Models.Item[] catalog,Predicate<Models.Item> filter,
                     String selected,String family,int kind,Consumer<Models.Item> choose) {
        if(host.isFinishing() || host.isDestroyed())return;
        LinearLayout rows=host.column();
        final android.app.Dialog[] dialog={null};
        for(Models.Item item:catalog){
            if(!filter.test(item))continue;
            boolean present=new File(new File(StoragePaths.root(),"models"),item.name).length()==item.size;
            boolean chosen=item.name.equals(selected);
            LinearLayout row=host.column();int padding=StudioUi.dp(host,14);
            row.setPadding(padding,padding,padding,padding);
            row.setBackground(StudioUi.surface(host,chosen?Color.rgb(52,40,82):StudioUi.BG,16,true));
            row.addView(host.label(item.name,15,StudioUi.PAGE_TEXT,true));
            TextView info=host.label(String.format(Locale.ROOT,"%.2f GB · ",item.size/1e9)+
                UiText.pick(host,present?"✓ На устройстве":"↓ Не скачана",present?"✓ On device":"↓ Not downloaded"),
                12,present?Color.rgb(113,220,169):StudioUi.PAGE_MUTED,false);
            row.addView(info);
            if(chosen)row.addView(host.label(UiText.pick(host,"Выбрана","Selected"),12,StudioUi.BRAND,true));
            row.setOnClickListener(v->{choose.accept(item);dialog[0].dismiss();});
            host.addModelActions(row,item,family,kind,info);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.bottomMargin=StudioUi.dp(host,8);rows.addView(row,params);
        }
        dialog[0]=StudioUi.showPanel(host,title,rows);
    }
    private EngineModelPicker() {}
}
