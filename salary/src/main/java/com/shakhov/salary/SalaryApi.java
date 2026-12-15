package com.shakhov.salary;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/** То, что общему приложению нужно от «Зарплаты»: мост для веб-страницы и данные для главной. */
public final class SalaryApi {
    /** JSON от страницы: {on, alarms:[{at,title}], shifts:[{start,end,label,alarm}], net}. */
    public static void sync(Context c, String json) {
        Store.save(c, json);
        Alarms.reschedule(c);
        ShiftWidget.updateAll(c);
    }
    public static int scheduledCount(Context c) { return Store.getCount(c); }
    public static void testAlarm(Context c) { Alarms.snooze(c, "Проверка будильника", 1); }

    /** Нетто за месяц, как его показывает страница (строка), или "". */
    public static String net(Context c) { return Store.load(c).optString("net", ""); }

    /** Ближайшая смена, которая ещё не закончилась: {start,end,label,alarm} или null. */
    public static JSONObject nextShift(Context c) {
        JSONArray s = Store.arr(Store.load(c), "shifts");
        long now = System.currentTimeMillis();
        for (int i = 0; i < s.length(); i++) {
            JSONObject x = s.optJSONObject(i);
            if (x != null && x.optLong("end", 0) > now) return x;
        }
        return null;
    }
    public static boolean hasData(Context c) { return Store.arr(Store.load(c), "shifts").length() > 0; }
}
