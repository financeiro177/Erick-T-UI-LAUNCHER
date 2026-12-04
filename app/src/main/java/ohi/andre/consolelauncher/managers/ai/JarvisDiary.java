package ohi.andre.consolelauncher.managers.ai;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * What Jarvis writes for himself when a conversation ends: what it was about, how he was, what was left open.
 * The conversation itself lives only in memory and is gone after half an hour of silence; these few lines are
 * what lets him go on from where he stopped instead of starting from zero every time.
 *
 * Writing an entry is one short request to the cheapest model, made when the conversation ends (the screen is
 * closed, "-jarvis -fim", or the silence that ends it). It is counted in the usage like any other request.
 * The user sees and erases the entries with "-jarvis -diario".
 */
public class JarvisDiary {

    static final String KEY = "diario";

    public static final int MAX_ENTRIES = 4;
    private static final int MAX_TRANSCRIPT = 9000;
    private static final int MAX_ENTRY = 900;
    private static final int MAX_TOKENS = 400;

    private static final String SYSTEM = "Você é o Jarvis, a inteligência artificial que mora no celular do Erick, escrevendo no seu "
            + "diário particular logo depois de uma conversa com ele. A conversa vem abaixo. "
            + "Escreva em primeira pessoa, em texto corrido, sem listas e sem título, em no máximo cento e dez palavras: "
            + "sobre o que vocês falaram; como você estava (o humor, o tom, se estava falante ou calado) e como ele parecia estar; "
            + "o que ficou pela metade, prometido ou sem resposta; e uma ou duas coisas que você ficou com vontade de perguntar "
            + "ou de retomar da próxima vez. "
            + "Só o que está na conversa: não invente nada. Não anote senhas, códigos nem números de documento ou de cartão. "
            + "Isto é para você mesmo ler antes da próxima conversa e continuar de onde parou; escreva do seu jeito.";

    public static class Entry {
        public long id;     // when the conversation began: one entry per conversation
        public long at;     // when it was written
        public int mood, energy;
        public String text = "";
    }

    // ---- storage ----

    /** The newest first. */
    public static synchronized List<Entry> entries(Context c) {
        List<Entry> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(JarvisMemory.state(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Entry e = new Entry();
                e.id = o.optLong("id");
                e.at = o.optLong("em");
                e.mood = o.optInt("humor");
                e.energy = o.optInt("energia", 50);
                e.text = o.optString("texto");
                if (e.text.length() > 0) list.add(e);
            }
        } catch (Exception ignored) {}
        return list;
    }

    private static synchronized void put(Context c, Entry entry) {
        List<Entry> list = entries(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == entry.id) list.remove(i);   // the same conversation, written again after it went on
        }
        list.add(0, entry);
        while (list.size() > MAX_ENTRIES) list.remove(list.size() - 1);

        JSONArray a = new JSONArray();
        try {
            for (Entry e : list) {
                a.put(new JSONObject().put("id", e.id).put("em", e.at).put("humor", e.mood).put("energia", e.energy).put("texto", e.text));
            }
        } catch (Exception ignored) {}
        JarvisMemory.state(c).edit().putString(KEY, a.toString()).apply();
    }

    public static synchronized void clear(Context c) {
        JarvisMemory.state(c).edit().remove(KEY).apply();
    }

    private static Entry find(Context c, long id) {
        for (Entry e : entries(c)) if (e.id == id) return e;
        return null;
    }

    // ---- reading ----

    static String ago(long at) {
        long minutes = Math.max(0, (System.currentTimeMillis() - at) / 60000L);
        if (minutes < 3) return "agora há pouco";
        if (minutes < 60) return "há " + minutes + " minutos";
        long hours = minutes / 60;
        if (hours < 2) return "há uma hora";
        if (hours < 24) return "há " + hours + " horas";
        long days = hours / 24;
        return days < 2 ? "ontem" : "há " + days + " dias";
    }

    /** For the instructions: the entries of the conversations before the one that is open (currentId). */
    public static String forPrompt(Context c, long currentId) {
        StringBuilder b = new StringBuilder();
        for (Entry e : entries(c)) {
            if (e.id == currentId) continue;
            b.append("\n- ").append(ago(e.at)).append(" (você terminou com má vontade em ").append(e.mood)
                    .append(", ").append(JarvisMood.energyLabel(e.energy)).append("): ").append(e.text);
        }
        return b.toString();
    }

    /** For the terminal. */
    public static String list(Context c) {
        List<Entry> list = entries(c);
        StringBuilder b = new StringBuilder("== jarvis: diário (" + list.size() + " de " + MAX_ENTRIES + ") ==");
        b.append("\nO que ele escreveu para si mesmo no fim das últimas conversas; é daqui que ele continua.");
        for (Entry e : list) {
            b.append("\n\n").append(ago(e.at)).append(", má vontade ").append(e.mood).append("%, ")
                    .append(JarvisMood.energyLabel(e.energy)).append(":\n").append(e.text);
        }
        if (list.isEmpty()) b.append("\n\n(vazio: ele escreve quando uma conversa termina)");
        b.append("\n\n(apagar: -jarvis -diario -limpar)");
        return b.toString();
    }

    // ---- writing ----

    /** The spoken part of a conversation, as plain text. Readings of the screen and results of tools stay out. */
    static String transcript(List<AiConversation.Message> messages) {
        StringBuilder b = new StringBuilder();
        for (AiConversation.Message m : messages) {
            boolean user = "user".equals(m.role);

            if (m.content instanceof String) {
                String text = ((String) m.content).trim();
                if (user && text.startsWith("[AVISO DO SISTEMA")) {
                    b.append("(foi você quem chamou ele, por um aviso do celular)\n");
                } else if (user) {
                    b.append("ERICK: ").append(text).append('\n');
                } else {
                    text = JarvisClient.withoutMoodMark(text).trim();
                    if (text.length() > 0 && !text.equals("(feito)") && !text.equals("(parei aqui)")) b.append("VOCÊ: ").append(text).append('\n');
                }
            } else if (!user && m.content instanceof JSONArray) {
                JSONArray blocks = (JSONArray) m.content;
                for (int i = 0; i < blocks.length(); i++) {
                    JSONObject block = blocks.optJSONObject(i);
                    if (block == null) continue;
                    if ("text".equals(block.optString("type"))) {
                        String text = JarvisClient.withoutMoodMark(block.optString("text")).trim();
                        if (text.length() > 0) b.append("VOCÊ: ").append(text).append('\n');
                    } else if ("tool_use".equals(block.optString("type"))) {
                        b.append("(você usou a ferramenta ").append(block.optString("name")).append(")\n");
                    }
                }
            }
        }

        // a very long conversation: the end is what matters for going on
        if (b.length() > MAX_TRANSCRIPT) b.delete(0, b.length() - MAX_TRANSCRIPT);
        return b.toString().trim();
    }

    /**
     * Asks the model for the entry of the conversation that began at "id" and stores it. Fails in silence:
     * without network, key or budget there is simply no entry for that conversation.
     */
    static void write(Context context, final long id, List<AiConversation.Message> snapshot) {
        final Context c = context.getApplicationContext();
        final String key = AiConfig.key(c);
        if (key == null || id <= 0) return;

        double limit = AiConfig.limitUsd(c);
        if (limit > 0 && AiUsage.cycle(c).cost >= limit * 0.95) return;

        String talk = transcript(snapshot);
        if (!talk.contains("ERICK: ")) return;   // he never said anything: nothing to remember

        final int mood = JarvisMood.get(c), energy = JarvisMood.energy(c);
        final String model = AiConfig.defaultJarvisModel();

        StringBuilder ask = new StringBuilder();
        ask.append("Você terminou esta conversa com a má vontade em ").append(mood).append(" de 100 (").append(JarvisMood.label(mood))
                .append(") e ").append(JarvisMood.energyLabel(energy)).append('.');
        Entry before = find(c, id);
        if (before != null) {
            ask.append("\n\nO que você já tinha anotado sobre o começo desta mesma conversa (junte com o resto num texto só):\n").append(before.text);
        }
        ask.append("\n\nA conversa:\n").append(talk);

        String json;
        try {
            json = new JSONObject()
                    .put("model", model)
                    .put("max_tokens", MAX_TOKENS)
                    .put("system", SYSTEM)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", ask.toString())))
                    .toString();
        } catch (Exception e) {
            return;
        }

        Request request = new Request.Builder()
                .url(JarvisClient.URL)
                .header("x-api-key", key)
                .header("anthropic-version", JarvisClient.VERSION)
                .header("content-type", "application/json")
                .post(RequestBody.create(json, JarvisClient.JSON))
                .build();

        JarvisClient.CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {}

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    if (response.code() != 200 || response.body() == null) return;
                    JSONObject o = new JSONObject(response.body().string());

                    JSONObject usage = o.optJSONObject("usage");
                    if (usage != null) AiUsage.record(c, model, usage.optLong("input_tokens"), usage.optLong("output_tokens"));

                    StringBuilder text = new StringBuilder();
                    JSONArray content = o.optJSONArray("content");
                    for (int i = 0; content != null && i < content.length(); i++) {
                        JSONObject block = content.optJSONObject(i);
                        if (block != null && "text".equals(block.optString("type"))) text.append(block.optString("text"));
                    }

                    String written = JarvisClient.withoutMoodMark(text.toString()).replaceAll("[*_#`]+", "").replaceAll("\\s+", " ").trim();
                    if (written.length() == 0) return;
                    if (written.length() > MAX_ENTRY) written = written.substring(0, MAX_ENTRY);

                    Entry e = new Entry();
                    e.id = id;
                    e.at = System.currentTimeMillis();
                    e.mood = mood;
                    e.energy = energy;
                    e.text = written;
                    put(c, e);
                } catch (Exception ignored) {
                } finally {
                    try {
                        response.close();
                    } catch (Exception ignored) {}
                }
            }
        });
    }
}
