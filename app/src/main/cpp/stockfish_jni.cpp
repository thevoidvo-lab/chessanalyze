#include <jni.h>
#include <unistd.h>
#include <pthread.h>
#include <cstdio>
#include <string>
#include <atomic>

extern int stockfish_main(int argc, char* argv[]);

static int g_inPipe[2] = {-1, -1};
static int g_outPipe[2] = {-1, -1};
static std::atomic<bool> g_started{false};
static pthread_t g_thread;

static void* engine_thread_fn(void*) {
    try {
        char arg0[] = "stockfish";
        char* argv[] = { arg0, nullptr };
        stockfish_main(1, argv);
    } catch (...) {
    }
    // Stockfish exited (e.g. after "quit") — allow nativeStart() to restart
    g_started.store(false);
    if (g_inPipe[1] >= 0) { close(g_inPipe[1]); g_inPipe[1] = -1; }
    if (g_outPipe[0] >= 0) { close(g_outPipe[0]); g_outPipe[0] = -1; }
    return nullptr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_chessanalyzer_StockfishEngine_nativeStart(JNIEnv*, jobject) {
    if (g_started.load()) return JNI_TRUE;

    if (pipe(g_inPipe) != 0 || pipe(g_outPipe) != 0) {
        return JNI_FALSE;
    }

    dup2(g_inPipe[0], STDIN_FILENO);
    dup2(g_outPipe[1], STDOUT_FILENO);
    dup2(g_outPipe[1], STDERR_FILENO);

    close(g_inPipe[0]);
    close(g_outPipe[1]);

    setvbuf(stdout, nullptr, _IONBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);

    int rc = pthread_create(&g_thread, nullptr, engine_thread_fn, nullptr);
    if (rc != 0) {
        close(g_inPipe[1]);
        close(g_outPipe[0]);
        g_inPipe[1] = -1;
        g_outPipe[0] = -1;
        return JNI_FALSE;
    }
    pthread_detach(g_thread);
    g_started.store(true);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_chessanalyzer_StockfishEngine_nativeSend(JNIEnv* env, jobject, jstring jcmd) {
    if (!g_started.load() || g_inPipe[1] < 0) return;
    const char* cmd = env->GetStringUTFChars(jcmd, nullptr);
    if (cmd) {
        std::string line(cmd);
        line.push_back('\n');
        write(g_inPipe[1], line.data(), line.size());
        env->ReleaseStringUTFChars(jcmd, cmd);
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_chessanalyzer_StockfishEngine_nativeReadLine(JNIEnv* env, jobject) {
    if (!g_started.load() || g_outPipe[0] < 0) return nullptr;
    std::string line;
    char ch = 0;
    while (true) {
        ssize_t n = read(g_outPipe[0], &ch, 1);
        if (n <= 0) {
            if (line.empty()) return nullptr;
            break;
        }
        if (ch == '\n') break;
        if (ch != '\r') line.push_back(ch);
    }
    return env->NewStringUTF(line.c_str());
}
