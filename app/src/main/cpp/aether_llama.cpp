// Aether Home – schlanke JNI-Brücke zu llama.cpp (GGUF, komplett offline).
//
//  - mmap ohne mlock: das Modell wird aus der Datei eingeblendet und bleibt im echten RAM,
//    ohne die Seiten festzunageln (Samsung „RAM Plus“ lagert dadurch nichts zusätzlich aus).
//  - Token-Streaming: jedes fertige UTF-8-Stück geht sofort an Kotlin (Satz-für-Satz-TTS).
//  - Prompt-Cache: der gemeinsame Anfang (System-Anweisung + bisheriger Verlauf) bleibt im
//    KV-Speicher und wird bei der nächsten Frage nicht neu berechnet → kurze Wartezeit.
//  - Abbruch jederzeit (Barge-In) über ein atomares Flag.

#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define TAG "AetherLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_once;
std::mutex g_error_mutex;
std::string g_last_error;

void set_error(const std::string &msg) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    g_last_error = msg;
    LOGW("%s", msg.c_str());
}

void log_callback(ggml_log_level level, const char *text, void * /*user*/) {
    if (level >= GGML_LOG_LEVEL_WARN && level != GGML_LOG_LEVEL_CONT) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
    }
}

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int n_ctx = 0;
    int n_batch = 256;
    std::vector<llama_token> cached;  // Tokens, die aktuell im KV-Speicher stehen (Sequenz 0)
    std::atomic<bool> cancel{false};
    std::mutex run_mutex;
};

/** Länge des vollständigen UTF-8-Präfixes (unvollständige Mehrbyte-Zeichen am Ende bleiben liegen). */
size_t complete_utf8_prefix(const std::string &s) {
    size_t n = s.size();
    if (n == 0) return 0;
    // höchstens 3 Bytes zurückgehen, um den Start des letzten Zeichens zu finden
    for (size_t back = 1; back <= 4 && back <= n; ++back) {
        unsigned char c = static_cast<unsigned char>(s[n - back]);
        if ((c & 0xC0) == 0x80) continue;  // Folgebyte
        size_t need = 1;
        if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return back >= need ? n : n - back;
    }
    return n;
}

bool decode_tokens(Session *s, const llama_token *tokens, int count) {
    int done = 0;
    while (done < count) {
        if (s->cancel.load()) return false;
        int chunk = std::min(s->n_batch, count - done);
        llama_batch batch = llama_batch_get_one(const_cast<llama_token *>(tokens + done), chunk);
        int rc = llama_decode(s->ctx, batch);
        if (rc != 0) {
            set_error("llama_decode fehlgeschlagen (" + std::to_string(rc) + ")");
            return false;
        }
        done += chunk;
    }
    return true;
}

void emit(JNIEnv *env, jobject listener, jmethodID on_bytes, const std::string &text) {
    if (text.empty()) return;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(text.size()));
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    env->CallVoidMethod(listener, on_bytes, arr);
    env->DeleteLocalRef(arr);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_aether_home_ai_LlamaNative_nativeLoad(JNIEnv *env, jobject, jstring jpath, jint n_ctx, jint n_threads, jint n_batch) {
    std::call_once(g_backend_once, [] {
        llama_log_set(log_callback, nullptr);
        llama_backend_init();
    });

    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;   // aus der Datei einblenden – schneller Start, kein doppelter Speicher
    mp.use_mlock = false; // nicht festnageln: Android darf bei Speichernot freigeben statt die App zu beenden
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) {
        set_error("Modelldatei konnte nicht geladen werden (beschädigt oder kein GGUF)");
        return 0;
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    cp.n_batch = static_cast<uint32_t>(n_batch);
    cp.n_ubatch = static_cast<uint32_t>(n_batch);
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    cp.no_perf = true;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        llama_model_free(model);
        set_error("Zu wenig Arbeitsspeicher für Kontextgröße " + std::to_string(n_ctx));
        return 0;
    }

    auto *s = new Session();
    s->model = model;
    s->ctx = ctx;
    s->vocab = llama_model_get_vocab(model);
    s->n_ctx = static_cast<int>(llama_n_ctx(ctx));
    s->n_batch = n_batch;
    LOGI("Modell geladen: ctx=%d threads=%d batch=%d", s->n_ctx, n_threads, n_batch);
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jint JNICALL
Java_com_aether_home_ai_LlamaNative_nativeGenerate(JNIEnv *env, jobject, jlong handle, jbyteArray jprompt, jint max_tokens,
                                                   jfloat temperature, jint top_k, jfloat top_p, jobject listener) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (!s) return -1;
    std::lock_guard<std::mutex> run(s->run_mutex);
    s->cancel.store(false);

    jclass cls = env->GetObjectClass(listener);
    jmethodID on_bytes = env->GetMethodID(cls, "onBytes", "([B)V");
    if (!on_bytes) return -1;

    // Prompt (UTF-8) → Tokens. Spezial-Tokens wie <|im_start|> werden als solche erkannt.
    jsize plen = env->GetArrayLength(jprompt);
    std::string prompt(static_cast<size_t>(plen), '\0');
    env->GetByteArrayRegion(jprompt, 0, plen, reinterpret_cast<jbyte *>(&prompt[0]));

    std::vector<llama_token> tokens(prompt.size() + 16);
    int n = llama_tokenize(s->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(),
                           static_cast<int32_t>(tokens.size()), /*add_special*/ false, /*parse_special*/ true);
    if (n < 0) {
        tokens.resize(static_cast<size_t>(-n));
        n = llama_tokenize(s->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(),
                           static_cast<int32_t>(tokens.size()), false, true);
    }
    if (n <= 0) {
        set_error("Prompt konnte nicht zerlegt werden");
        return -1;
    }
    tokens.resize(static_cast<size_t>(n));

    // Passt nicht in den Kontext? Vorne kürzen (Kotlin hält den Verlauf normalerweise klein genug).
    int room = s->n_ctx - max_tokens - 8;
    if (room < 64) {
        set_error("Kontext zu klein");
        return -1;
    }
    if (static_cast<int>(tokens.size()) > room) {
        tokens.erase(tokens.begin(), tokens.begin() + (static_cast<long>(tokens.size()) - room));
        s->cached.clear();
    }

    // Gemeinsamen Anfang mit dem KV-Speicher wiederverwenden.
    llama_memory_t mem = llama_get_memory(s->ctx);
    size_t common = 0;
    while (common < s->cached.size() && common < tokens.size() && s->cached[common] == tokens[common]) ++common;
    if (common == tokens.size() && common > 0) --common;  // mindestens ein Token neu berechnen (für die Logits)
    if (common == 0) {
        llama_memory_clear(mem, true);
    } else if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1)) {
        llama_memory_clear(mem, true);
        common = 0;
    }
    s->cached.assign(tokens.begin(), tokens.begin() + static_cast<long>(common));

    if (!decode_tokens(s, tokens.data() + common, static_cast<int>(tokens.size() - common))) {
        s->cached.clear();
        llama_memory_clear(mem, true);
        return s->cancel.load() ? 0 : -1;
    }
    s->cached = tokens;

    // Sampler: leichte Wiederholungsstrafe, Top-K/Top-P, Temperatur.
    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string pending;
    int generated = 0;
    char piece[256];
    while (generated < max_tokens && !s->cancel.load()) {
        llama_token tok = llama_sampler_sample(smpl, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, tok)) break;
        int len = llama_token_to_piece(s->vocab, tok, piece, sizeof(piece), 0, /*special*/ false);
        if (len > 0) pending.append(piece, static_cast<size_t>(len));
        size_t ok = complete_utf8_prefix(pending);
        if (ok > 0) {
            emit(env, listener, on_bytes, pending.substr(0, ok));
            pending.erase(0, ok);
            if (env->ExceptionCheck()) break;
        }
        ++generated;
        llama_token next = tok;
        if (!decode_tokens(s, &next, 1)) break;
        s->cached.push_back(tok);
    }
    if (!pending.empty() && !s->cancel.load()) emit(env, listener, on_bytes, pending);
    llama_sampler_free(smpl);
    return generated;
}

JNIEXPORT void JNICALL
Java_com_aether_home_ai_LlamaNative_nativeCancel(JNIEnv *, jobject, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (s) s->cancel.store(true);
}

JNIEXPORT void JNICALL
Java_com_aether_home_ai_LlamaNative_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (!s) return;
    s->cancel.store(true);
    {
        std::lock_guard<std::mutex> run(s->run_mutex);
        if (s->ctx) llama_free(s->ctx);
        if (s->model) llama_model_free(s->model);
    }
    delete s;
}

JNIEXPORT jstring JNICALL
Java_com_aether_home_ai_LlamaNative_nativeLastError(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

}  // extern "C"
