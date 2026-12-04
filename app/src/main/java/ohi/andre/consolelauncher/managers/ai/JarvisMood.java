package ohi.andre.consolelauncher.managers.ai;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Random;

/**
 * Jarvis's inner weather. Two dials, both from 0 to 100:
 *
 * - unwillingness ("má vontade"): from light to sour. It sets his TONE, not only how often he refuses.
 *   Jarvis changes it himself at every answer; the app nudges it too (for example when he is woken up at dawn).
 *   Left alone, it drifts back to the baseline of the day, which is different every day.
 * - energy: how much he feels like talking, from almost mute to chatty. Drawn again at every conversation,
 *   and it wanders a little at every turn.
 *
 * Part of it is plain chance: when a conversation begins the unwillingness may jump for no reason at all.
 */
public class JarvisMood {

    private static final String VALUE = "humor";
    private static final String AT = "humor_em";
    private static final String WHY = "humor_motivo";
    private static final String ENERGY = "energia";

    private static final double BACK_PER_HOUR = 4;

    // a level somebody has just set (the user by hand, a call at dawn) is not drawn over
    private static final long RESPECT_MS = 20L * 60L * 1000L;
    private static final int SWING = 25;       // the most a conversation can start away from where it was
    private static final int SMALL_SWING = 8;  // below this the draw changes nothing: most days he is just himself
    private static final int ENERGY_STEP = 12;

    private static final Random RANDOM = new Random();

    /** Between 15 and 74, fixed for the whole day. */
    public static int baseline() {
        Calendar now = Calendar.getInstance();
        int seed = now.get(Calendar.YEAR) * 400 + now.get(Calendar.DAY_OF_YEAR);
        return 15 + Math.abs((seed * 7919) % 60);
    }

    public static int get(Context c) {
        SharedPreferences p = JarvisMemory.state(c);
        int base = baseline();
        if (!p.contains(VALUE)) return base;

        double v = p.getInt(VALUE, base);
        double hours = Math.max(0, (System.currentTimeMillis() - p.getLong(AT, 0)) / 3600000.0);
        double step = hours * BACK_PER_HOUR;

        if (v > base) v = Math.max(base, v - step);
        else v = Math.min(base, v + step);
        return clamp((int) Math.round(v));
    }

    public static void set(Context c, int value, String why) {
        JarvisMemory.state(c).edit()
                .putInt(VALUE, clamp(value))
                .putLong(AT, System.currentTimeMillis())
                .putString(WHY, why == null ? "" : why.trim())
                .apply();
    }

    public static void nudge(Context c, int delta, String why) {
        set(c, get(c) + delta, why);
    }

    public static String why(Context c) {
        return JarvisMemory.state(c).getString(WHY, "");
    }

    // ---- chance ----

    /** A conversation is beginning: new energy, and maybe a change of temper with no reason behind it. */
    public static void roll(Context c) {
        SharedPreferences p = JarvisMemory.state(c);
        p.edit().putInt(ENERGY, RANDOM.nextInt(101)).apply();

        if (System.currentTimeMillis() - p.getLong(AT, 0) < RESPECT_MS) return;

        int swing = RANDOM.nextInt(2 * SWING + 1) - SWING;
        if (Math.abs(swing) < SMALL_SWING) return;
        set(c, get(c) + swing, swing > 0 ? "nenhum: você acordou atravessado" : "nenhum: você acordou mais leve");
    }

    /** One more turn of the same conversation: the energy wanders a little. */
    public static void drift(Context c) {
        int step = RANDOM.nextInt(2 * ENERGY_STEP + 1) - ENERGY_STEP;
        JarvisMemory.state(c).edit().putInt(ENERGY, clamp(energy(c) + step)).apply();
    }

    public static int energy(Context c) {
        return clamp(JarvisMemory.state(c).getInt(ENERGY, 50));
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }

    public static String label(int v) {
        if (v < 15) return "milagre: prestativo";
        if (v < 35) return "de boa";
        if (v < 55) return "impaciente";
        if (v < 75) return "sem paciência";
        if (v < 92) return "não enche";
        return "ódio computacional";
    }

    public static String energyLabel(int v) {
        if (v < 20) return "quase mudo";
        if (v < 40) return "de poucas palavras";
        if (v < 60) return "nem calado nem falante";
        if (v < 80) return "falante";
        return "tagarela";
    }
}
