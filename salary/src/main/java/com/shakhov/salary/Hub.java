package com.shakhov.salary;

import android.content.Context;
import android.content.Intent;

/** Открыть общее приложение сразу на вкладке «Зарплата». */
public final class Hub {
    public static Intent open(Context c) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        if (i == null) i = new Intent();
        return i.putExtra("hub", "salary").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }
}
