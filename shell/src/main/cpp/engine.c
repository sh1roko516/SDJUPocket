#include <jni.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "cutils.h"
#include "quickjs.h"

enum { OK = 0, SCRIPT_ERROR = 1, TIMEOUT = 2, RESOURCE_LIMIT = 3, BAD_RESULT = 4 };
enum {
    MAX_SCRIPT = 128 * 1024, MAX_SETTINGS = 16 * 1024, MAX_RESULT = 4096, MAX_SERVICE_REPLY = 12 * 1024,
    MAX_SERVICE_INPUT = 32 * 1024, MAX_MESSAGE = 16 * 1024, MAX_RESPONSE = 32 * 1024, MAX_CALLS = 32, MAX_JOBS = 1024,
    HEAP_LIMIT = 8 * 1024 * 1024, STACK_LIMIT = 384 * 1024,
    TIME_LIMIT_NS = 400 * 1000 * 1000
};

// Only borrowed on this JNI call's thread. No global refs survive a run.
typedef struct {
    JNIEnv *env;
    jobject receiver;
    jmethodID exchange;
} Bridge;

typedef struct {
    int64_t deadline, wall_deadline;
    int failure, calls, jobs;
    const Bridge *bridge;
} Budget;

static int64_t now_ns(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return -1;
    return (int64_t)ts.tv_sec * INT64_C(1000000000) + ts.tv_nsec;
}

static int interrupted(JSRuntime *rt, void *opaque) {
    (void)rt;
    Budget *budget = opaque;
    int64_t now = now_ns();
    if (!budget->failure && (now < 0 || now >= budget->deadline || now >= budget->wall_deadline))
        budget->failure = TIMEOUT;
    return budget->failure != 0;
}

// Account for QuickJS arenas and large blocks. Record exhaustion independently
// of guest exceptions, even if the script catches the allocation failure.
typedef union {
    max_align_t alignment;
    size_t size;
} Block;

static size_t usable(const void *ptr) {
    return ptr ? ((const Block *)ptr)[-1].size : 0;
}

static void release(JSMallocState *s, void *ptr) {
    if (!ptr) return;
    s->malloc_size -= sizeof(Block) + usable(ptr);
    s->malloc_count--;
    free((Block *)ptr - 1);
}

static void *resize(JSMallocState *s, void *ptr, size_t size) {
    if (size == 0) {
        release(s, ptr);
        return NULL;
    }
    Block *old = ptr ? (Block *)ptr - 1 : NULL;
    const size_t other = s->malloc_size - (old ? sizeof(Block) + old->size : 0);
    const size_t limit = s->malloc_limit < HEAP_LIMIT ? s->malloc_limit : HEAP_LIMIT;
    const size_t room = other < limit ? limit - other : 0;
    const int adding = old == NULL;
    Block *block = NULL;
    if (room > sizeof(Block) && size <= room - sizeof(Block))
        block = realloc(old, sizeof(Block) + size);
    if (!block) {
        ((Budget *)s->opaque)->failure = RESOURCE_LIMIT;
        return NULL;
    }
    s->malloc_count += adding;
    s->malloc_size = other + sizeof(Block) + size;
    block->size = size;
    return block + 1;
}

static void *allocate(JSMallocState *s, size_t size) {
    return resize(s, NULL, size);
}

static const JSMallocFunctions allocator = { allocate, release, resize, usable };

// QuickJS can encode lone UTF-16 surrogates. Only scalar UTF-8 crosses IPC.
static int valid_text(const char *text, size_t length) {
    const uint8_t *p = (const uint8_t *)text, *end = p + length;
    while (p < end) {
        int c = unicode_from_utf8(p, (int)(end - p), &p);
        if (c <= 0 || c > 0x10ffff || is_surrogate(c)) return 0;
    }
    return length > 0;
}

static int copy_text(JSContext *ctx, JSValue result, jbyte *out, size_t *size, int limit) {
    if (!JS_IsString(result)) return BAD_RESULT;
    // Bound flattening/encoding work before checking the actual UTF-8 byte count.
    JSValue units = JS_GetPropertyStr(ctx, result, "length");
    int32_t count = 0;
    if (JS_IsNumber(units)) JS_ToInt32(ctx, &count, units);
    JS_FreeValue(ctx, units);
    if (count < 1 || count > limit) return BAD_RESULT;
    size_t n;
    const char *text = JS_ToCStringLen(ctx, &n, result);
    if (!text) return RESOURCE_LIMIT;
    int valid = n <= (size_t)limit && valid_text(text, n);
    if (valid) {
        memcpy(out, text, n);
        *size = n;
    }
    JS_FreeCString(ctx, text);
    return valid ? OK : BAD_RESULT;
}

static JSValue exchange(JSContext *ctx, JSValueConst self, int argc, JSValueConst *argv) {
    (void)self;
    Budget *budget = JS_GetContextOpaque(ctx);
    const Bridge *bridge = budget->bridge;
    JNIEnv *env = bridge->env;
    jbyteArray request = NULL, response = NULL;
    jbyte buffer[MAX_RESPONSE];
    size_t size;
    JSValue value = JS_UNDEFINED;
    int status = SCRIPT_ERROR;
    if (interrupted(NULL, budget)) goto finish;
    if (++budget->calls > MAX_CALLS) {
        status = RESOURCE_LIMIT;
        goto finish;
    }
    status = argc == 1 ? copy_text(ctx, argv[0], buffer, &size, MAX_MESSAGE) : BAD_RESULT;
    if (status != OK || budget->failure) goto finish;
    status = SCRIPT_ERROR;
    request = (*env)->NewByteArray(env, (jsize)size);
    if (!request) goto finish;
    (*env)->SetByteArrayRegion(env, request, 0, (jsize)size, buffer);
    if ((*env)->ExceptionCheck(env)) goto finish;

    // Exclude only the synchronous host wait from the interpreter budget.
    // The isolated process watchdog also covers a call that never returns.
    int64_t start = now_ns();
    if (start < 0 || start >= budget->deadline || start >= budget->wall_deadline) {
        status = TIMEOUT;
        goto finish;
    }
    response = (*env)->CallObjectMethod(env, bridge->receiver, bridge->exchange, request);
    int64_t end = now_ns();
    if (end < start || end >= budget->wall_deadline) {
        status = TIMEOUT;
        goto finish;
    }
    budget->deadline += end - start;
    if ((*env)->ExceptionCheck(env) || !response) goto finish;
    jsize length = (*env)->GetArrayLength(env, response);
    if (length <= 0 || length > MAX_RESPONSE) {
        status = BAD_RESULT;
        goto finish;
    }
    (*env)->GetByteArrayRegion(env, response, 0, length, buffer);
    if ((*env)->ExceptionCheck(env)) goto finish;
    if (!valid_text((const char *)buffer, length)) {
        status = BAD_RESULT;
        goto finish;
    }
    value = JS_NewStringLen(ctx, (const char *)buffer, length);
    status = OK;
finish:
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (request) (*env)->DeleteLocalRef(env, request);
    if (response) (*env)->DeleteLocalRef(env, response);
    if (!budget->failure) budget->failure = status;
    if (budget->failure) {
        JS_FreeValue(ctx, value);
        return JS_ThrowInternalError(ctx, "Exchange failed");
    }
    return value;
}

// Pump only until the requested promise settles. Unrelated queued jobs must
// not perform side effects after the result has been produced.
static int settle(JSContext *ctx, JSValue promise) {
    JSRuntime *rt = JS_GetRuntime(ctx);
    Budget *budget = JS_GetContextOpaque(ctx);
    while (JS_PromiseState(ctx, promise) == JS_PROMISE_PENDING) {
        if (interrupted(rt, budget)) return budget->failure;
        if (++budget->jobs > MAX_JOBS) return RESOURCE_LIMIT;
        int ran = JS_ExecutePendingJob(rt, NULL);
        if (ran <= 0) return ran == 0 ? BAD_RESULT : SCRIPT_ERROR;
    }
    switch (JS_PromiseState(ctx, promise)) {
        case JS_PROMISE_FULFILLED: return OK;
        case JS_PROMISE_REJECTED: return SCRIPT_ERROR;
        default: return BAD_RESULT;
    }
}

static int evaluate(JSContext *ctx, const char *source, size_t script_size,
                    const char *json, size_t json_size, jbyte *out, size_t *size) {
    Budget *budget = JS_GetContextOpaque(ctx);
    int status = SCRIPT_ERROR;
    JSValue module = JS_UNDEFINED, init = JS_UNDEFINED, exports = JS_UNDEFINED;
    JSValue fn = JS_UNDEFINED, result = JS_UNDEFINED;
    JSValue args[] = { JS_ParseJSON(ctx, json, json_size, "input"), JS_UNDEFINED };
    if (!JS_IsObject(args[0]) || JS_IsArray(ctx, args[0]) != 0) goto finish;

    // No module loader, CLI helpers, global host functions or external bytecode.
    module = JS_Eval(ctx, source, script_size, "main.js",
                     JS_EVAL_TYPE_MODULE | JS_EVAL_FLAG_COMPILE_ONLY);
    if (JS_VALUE_GET_TAG(module) != JS_TAG_MODULE) goto finish;
    init = JS_EvalFunction(ctx, JS_DupValue(ctx, module));
    if (JS_IsException(init)) goto finish;
    if (budget->bridge) {
        int settled = settle(ctx, init);
        if (settled != OK) {
            status = settled;
            goto finish;
        }
        args[1] = JS_NewCFunction(ctx, exchange, "exchange", 1);
        if (JS_IsException(args[1])) goto finish;
    } else if (JS_PromiseState(ctx, init) != JS_PROMISE_FULFILLED) goto finish;
    exports = JS_GetModuleNamespace(ctx, JS_VALUE_GET_PTR(module));
    if (JS_IsException(exports)) goto finish;
    fn = JS_GetPropertyStr(ctx, exports, budget->bridge ? "invoke" : "compute");
    if (JS_IsException(fn)) goto finish;
    if (!JS_IsFunction(ctx, fn)) {
        status = BAD_RESULT;
        goto finish;
    }
    result = JS_Call(ctx, fn, JS_UNDEFINED, budget->bridge ? 2 : 1, args);
    if (JS_IsException(result)) goto finish;
    if (budget->bridge && JS_IsObject(result)) {
        status = settle(ctx, result);
        if (status != OK) goto finish;
        JSValue resolved = JS_PromiseResult(ctx, result);
        JS_FreeValue(ctx, result);
        result = resolved;
    }
    status = copy_text(ctx, result, out, size, budget->bridge ? MAX_SERVICE_REPLY : MAX_RESULT);

finish:
    JS_FreeValue(ctx, result);
    JS_FreeValue(ctx, fn);
    JS_FreeValue(ctx, exports);
    JS_FreeValue(ctx, init);
    JS_FreeValue(ctx, module);
    JS_FreeValue(ctx, args[1]);
    JS_FreeValue(ctx, args[0]);
    return status;
}

static int run_once(const char *source, size_t script_size, const char *json,
                    size_t json_size, const Bridge *bridge, jbyte *out, size_t *size) {
    int64_t start = now_ns();
    if (start < 0) return TIMEOUT;
    Budget budget = {
        .deadline = start + TIME_LIMIT_NS,
        .wall_deadline = start + INT64_C(24000000000),
        .bridge = bridge,
    };
    JSRuntime *rt = JS_NewRuntime2(&allocator, &budget);
    if (!rt) return RESOURCE_LIMIT;
    JS_SetMemoryLimit(rt, HEAP_LIMIT);
    JS_SetMaxStackSize(rt, STACK_LIMIT);
    JS_SetInterruptHandler(rt, interrupted, &budget);
    JS_SetCanBlock(rt, 0);
    JSContext *ctx = JS_NewContext(rt);
    int status = RESOURCE_LIMIT;
    if (ctx) {
        JS_SetContextOpaque(ctx, &budget);
        status = evaluate(ctx, source, script_size, json, json_size, out, size);
        JS_FreeContext(ctx);
    }
    JS_FreeRuntime(rt);
    return interrupted(NULL, &budget) ? budget.failure : status;
}

static jbyteArray execute(JNIEnv *env, jbyteArray script, jbyteArray input, const Bridge *bridge) {
    jbyte output[1 + MAX_SERVICE_REPLY] = { SCRIPT_ERROR };
    size_t length = 0;
    jsize a = script ? (*env)->GetArrayLength(env, script) : 0;
    jsize b = input ? (*env)->GetArrayLength(env, input) : 0;
    if (a > 0 && a <= MAX_SCRIPT && b > 0 && b <= (bridge ? MAX_SERVICE_INPUT : MAX_SETTINGS)) {
        // JS_Eval and JS_ParseJSON both require a trailing NUL. Do not pin JVM
        // arrays while running untrusted code.
        char *source = calloc((size_t)a + b + 2, 1);
        if (source) {
            char *json = source + a + 1;
            (*env)->GetByteArrayRegion(env, script, 0, a, (jbyte *)source);
            if (!(*env)->ExceptionCheck(env))
                (*env)->GetByteArrayRegion(env, input, 0, b, (jbyte *)json);
            if ((*env)->ExceptionCheck(env)) {
                free(source);
                return NULL;
            }
            if (valid_text(source, a) && valid_text(json, b))
                output[0] = run_once(source, a, json, b, bridge, output + 1, &length);
            free(source);
        } else {
            output[0] = RESOURCE_LIMIT;
        }
    }
    jsize bytes = output[0] == OK ? (jsize)length + 1 : 1;
    jbyteArray response = (*env)->NewByteArray(env, bytes);
    if (response) (*env)->SetByteArrayRegion(env, response, 0, bytes, output);
    return response;
}

JNIEXPORT jbyteArray JNICALL
Java_com_sh1roko_sdjupocket_dev_QuickJs_compute(JNIEnv *env, jobject self,
                                                jbyteArray script, jbyteArray settingsJson) {
    (void)self;
    return execute(env, script, settingsJson, NULL);
}

JNIEXPORT jbyteArray JNICALL
Java_com_sh1roko_sdjupocket_dev_QuickJs_invoke(JNIEnv *env, jobject self, jbyteArray script,
                                               jbyteArray input, jobject receiver) {
    (void)self;
    if (!receiver) return NULL;
    jclass type = (*env)->GetObjectClass(env, receiver);
    if (!type) return NULL;
    jmethodID method = (*env)->GetMethodID(env, type, "exchange", "([B)[B");
    (*env)->DeleteLocalRef(env, type);
    if (!method) return NULL;
    Bridge bridge = { env, receiver, method };
    return execute(env, script, input, &bridge);
}
