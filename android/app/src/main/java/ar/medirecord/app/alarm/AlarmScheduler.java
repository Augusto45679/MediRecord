package ar.medirecord.app.alarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import ar.medirecord.app.MainActivity;

/** Programa las tomas con AlarmManager.setAlarmClock: exacto y exento del ahorro de batería (Doze). */
public final class AlarmScheduler {
    static final String EXTRA_ID = "id";
    static final String EXTRA_DOSE = "doseId";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_BODY = "body";

    private AlarmScheduler() {}

    // Al iniciar el proceso o cambiar el permiso, volver a registrar incluso las que coinciden.
    private static Boolean lastExact;

    static synchronized void replace(Context c, JSONArray alarms, boolean sound, boolean vibration) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms();
        Map<Integer, JSONObject> previous = new HashMap<>();
        JSONArray stored = AlarmStore.alarms(c);
        for (int i = 0; i < stored.length(); i++) {
            JSONObject a = stored.optJSONObject(i);
            if (a != null) previous.put(a.optInt("id"), a);
        }
        long now = System.currentTimeMillis();
        JSONArray changed = new JSONArray();
        for (int i = 0; i < alarms.length(); i++) {
            JSONObject a = alarms.optJSONObject(i);
            if (a == null) continue;
            JSONObject old = previous.remove(a.optInt("id"));
            if (lastExact != null && lastExact == exact && old != null && old.toString().equals(a.toString())) continue;
            changed.put(a);
        }
        // Una alarma vencida puede estar en tránsito o demorada por Android.
        // Cancelarla al refrescar justo a la hora de la toma puede impedir su entrega.
        JSONArray removed = new JSONArray();
        for (JSONObject a : previous.values()) {
            if (a.optLong("at") > now) removed.put(a);
        }
        cancel(c, removed);
        // AlarmManager reemplaza el mismo PendingIntent sin cancelarlo primero.
        schedule(c, changed);
        AlarmStore.save(c, alarms, sound, vibration);
        lastExact = exact;
    }

    static synchronized void cancelAll(Context c) {
        cancel(c, AlarmStore.alarms(c));
        AlarmStore.save(c, new JSONArray(), AlarmStore.sound(c), AlarmStore.vibration(c));
    }

    /** Vuelve a programar lo guardado (después de reiniciar o actualizar la app). */
    static synchronized void scheduleStored(Context c) {
        schedule(c, AlarmStore.alarms(c));
    }

    private static void schedule(Context c, JSONArray alarms) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < alarms.length(); i++) {
            JSONObject a = alarms.optJSONObject(i);
            if (a == null || a.optLong("at") <= now) continue;
            set(c, a.optInt("id"), a.optLong("at"), a.optString("doseId"), a.optString("title"), a.optString("body"));
        }
    }

    static void set(Context c, int id, long at, String doseId, String title, String body) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent fire = firePendingIntent(c, id, doseId, title, body);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            // Sin permiso de alarma exacta: igual suena, aunque Android puede demorarla unos minutos.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire);
            return;
        }
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent show = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), fire);
    }

    private static void cancel(Context c, JSONArray alarms) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        for (int i = 0; i < alarms.length(); i++) {
            JSONObject a = alarms.optJSONObject(i);
            if (a == null) continue;
            PendingIntent pi = PendingIntent.getBroadcast(
                c, a.optInt("id"), new Intent(c, AlarmReceiver.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        }
    }

    private static PendingIntent firePendingIntent(Context c, int id, String doseId, String title, String body) {
        Intent i = new Intent(c, AlarmReceiver.class)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_DOSE, doseId)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
