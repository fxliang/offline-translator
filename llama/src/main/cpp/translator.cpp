#include <android/log.h>
#include <jni.h>

#include "llama.h"
#include "ggml-backend.h"
#include "chat.h"
#include "common.h"
#include "sampling.h"

#include <algorithm>
#include <cstring>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

namespace {
constexpr int32_t context_size = 4096;
constexpr int32_t batch_size = 512;
constexpr int32_t max_output_tokens = 1024;
llama_model * model = nullptr;
llama_context * context = nullptr;
llama_sampler * sampler = nullptr;
const llama_vocab * vocab = nullptr;
common_chat_templates_ptr chat_templates;
std::mutex native_mutex;

const char * backend_device_type_name(enum ggml_backend_dev_type type) {
    switch (type) {
        case GGML_BACKEND_DEVICE_TYPE_CPU: return "CPU";
        case GGML_BACKEND_DEVICE_TYPE_GPU: return "GPU";
        case GGML_BACKEND_DEVICE_TYPE_IGPU: return "IGPU";
        case GGML_BACKEND_DEVICE_TYPE_ACCEL: return "ACCEL";
        case GGML_BACKEND_DEVICE_TYPE_META: return "META";
    }
    return "unknown";
}

bool is_complete_utf8(const std::string & text) {
    size_t index = 0;
    while (index < text.size()) {
        const unsigned char first = static_cast<unsigned char>(text[index]);
        size_t length = 1;
        if ((first & 0x80) == 0) {
            length = 1;
        } else if ((first & 0xE0) == 0xC0) {
            length = 2;
        } else if ((first & 0xF0) == 0xE0) {
            length = 3;
        } else if ((first & 0xF8) == 0xF0) {
            length = 4;
        } else {
            return false;
        }
        if (index + length > text.size()) {
            return false;
        }
        for (size_t continuation = 1; continuation < length; ++continuation) {
            if ((static_cast<unsigned char>(text[index + continuation]) & 0xC0) != 0x80) {
                return false;
            }
        }
        index += length;
    }
    return true;
}

void free_model() {
    if (sampler != nullptr) {
        llama_sampler_free(sampler);
        sampler = nullptr;
    }
    if (context != nullptr) {
        llama_free(context);
        context = nullptr;
    }
    if (model != nullptr) {
        llama_model_free(model);
        model = nullptr;
    }
    vocab = nullptr;
    chat_templates.reset();
}

std::string to_string(JNIEnv * env, jstring value) {
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars == nullptr ? "" : chars);
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(value, chars);
    }
    return result;
}

bool decode_tokens(const std::vector<llama_token> & tokens) {
    for (size_t offset = 0; offset < tokens.size(); offset += batch_size) {
        const int32_t count = std::min<int32_t>(batch_size, static_cast<int32_t>(tokens.size() - offset));
        llama_batch_ext * batch = llama_batch_ext_init(context);
        for (int32_t i = 0; i < count; ++i) {
            const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[offset + i]);
            if (index < 0) {
                llama_batch_ext_free(batch);
                return false;
            }
            const llama_pos position = static_cast<llama_pos>(offset + i);
            llama_batch_ext_set_pos(batch, index, &position);
            llama_batch_ext_set_output_logits(batch, index, offset + i == tokens.size() - 1);
        }
        const int result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch);
        llama_batch_ext_free(batch);
        if (result != 0) {
            return false;
        }
    }
    return true;
}
}

extern "C" JNIEXPORT void JNICALL
Java_org_offlinetranslator_llama_LocalTranslator_nativeInit(JNIEnv * env, jobject, jstring library_directory) {
    std::lock_guard<std::mutex> lock(native_mutex);
    common_init();
    llama_log_set([](enum ggml_log_level level, const char * text, void *) {
        const int priority = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR :
                             level == GGML_LOG_LEVEL_WARN ? ANDROID_LOG_WARN : ANDROID_LOG_INFO;
        __android_log_write(priority, "llama.cpp", text);
        if (text != nullptr && std::strstr(text, "offloaded ") != nullptr &&
            std::strstr(text, "layers to GPU") != nullptr) {
            __android_log_print(ANDROID_LOG_INFO, "translator", "GPU offload report: %s", text);
        }
    }, nullptr);
    const std::string directory = to_string(env, library_directory);
    __android_log_print(ANDROID_LOG_INFO, "translator", "backend search directory=%s", directory.c_str());
    ggml_backend_load_all_from_path(directory.c_str());
    llama_backend_init();
    size_t vulkan_devices = 0;
    __android_log_print(ANDROID_LOG_INFO, "translator", "backend device count=%zu", ggml_backend_dev_count());
    for (size_t i = 0; i < ggml_backend_dev_count(); ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        ggml_backend_reg_t reg = ggml_backend_dev_backend_reg(dev);
        const char * backend_name = ggml_backend_reg_name(reg);
        const char * device_name = ggml_backend_dev_name(dev);
        const char * description = ggml_backend_dev_description(dev);
        if (backend_name != nullptr && std::strcmp(backend_name, "Vulkan") == 0) {
            ++vulkan_devices;
        }
        __android_log_print(ANDROID_LOG_INFO, "translator",
                "backend[%zu] backend=%s device=%s type=%s description=%s",
                i, backend_name == nullptr ? "unknown" : backend_name,
                device_name == nullptr ? "unknown" : device_name,
                backend_device_type_name(ggml_backend_dev_type(dev)),
                description == nullptr ? "" : description);
    }
    __android_log_print(ANDROID_LOG_INFO, "translator", "Vulkan device count=%zu", vulkan_devices);
}

extern "C" JNIEXPORT jint JNICALL
Java_org_offlinetranslator_llama_LocalTranslator_nativeLoadModel(JNIEnv * env, jobject, jstring model_path, jboolean index_model) {
    std::lock_guard<std::mutex> lock(native_mutex);
    free_model();
    const std::string path = to_string(env, model_path);
    const int32_t threads = std::clamp<int32_t>(static_cast<int32_t>(sysconf(_SC_NPROCESSORS_ONLN)) - 2, 2, 4);

    auto load = [&](int32_t gpu_layers) -> bool {
        free_model();
        __android_log_print(ANDROID_LOG_INFO, "translator", "load gpu_layers=%d path=%s", gpu_layers, path.c_str());
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = gpu_layers;
        model = llama_model_load_from_file(path.c_str(), model_params);
        if (model == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, "translator", "model load failed gpu_layers=%d", gpu_layers);
            return false;
        }

        vocab = llama_model_get_vocab(model);
        llama_context_params context_params = llama_context_default_params();
        context_params.n_ctx = std::min<uint32_t>(context_size, llama_model_n_ctx_train(model));
        context_params.n_batch = batch_size;
        context_params.n_ubatch = batch_size;
        context_params.n_threads = threads;
        context_params.n_threads_batch = threads;
        context = llama_init_from_model(model, context_params);
        if (context == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, "translator", "context init failed gpu_layers=%d", gpu_layers);
            free_model();
            return false;
        }
        __android_log_print(ANDROID_LOG_INFO, "translator",
                "model load ok gpu_layers_request=%d model_layers=%d",
                gpu_layers, llama_model_n_layer(model));
        return true;
    };

#ifdef TRANSLATOR_VULKAN
    if (!load(-1)) {
        __android_log_print(ANDROID_LOG_WARN, "translator", "Vulkan-requested load failed; retrying with CPU");
        if (!load(0)) {
            return 1;
        }
    }
#else
    if (!load(0)) {
        return 1;
    }
#endif

    chat_templates = common_chat_templates_init(model, "");
    if (index_model) {
        llama_sampler_chain_params params = llama_sampler_chain_default_params();
        params.no_perf = true;
        sampler = llama_sampler_chain_init(params);
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_params params = llama_sampler_chain_default_params();
        params.no_perf = true;
        sampler = llama_sampler_chain_init(params);
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
            llama_vocab_n_tokens(vocab), 64, 1.05f, 0.0f, 0.0f));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.6f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_offlinetranslator_llama_LocalTranslator_nativeTranslate(JNIEnv * env, jobject, jstring prompt_text) {
    std::lock_guard<std::mutex> lock(native_mutex);
    if (model == nullptr || context == nullptr || sampler == nullptr) {
        return env->NewStringUTF("模型尚未加载");
    }
    llama_memory_clear(llama_get_memory(context), true);
    llama_sampler_reset(sampler);

    const std::string prompt = to_string(env, prompt_text);
    common_chat_msg user_message;
    user_message.role = "user";
    user_message.content = prompt;
    common_chat_templates_inputs template_inputs;
    template_inputs.messages.push_back(std::move(user_message));
    template_inputs.use_jinja = true;
    template_inputs.enable_thinking = false;
    template_inputs.chat_template_kwargs["enable_thinking"] = "false";
    const std::string formatted_prompt = common_chat_templates_apply(chat_templates.get(), template_inputs).prompt.str();
    const int32_t token_count = -llama_tokenize(vocab, formatted_prompt.c_str(), formatted_prompt.size(), nullptr, 0, true, true);
    if (token_count <= 0 || token_count + max_output_tokens >= llama_n_ctx(context)) {
        return env->NewStringUTF("输入文本过长，请缩短后重试。");
    }
    std::vector<llama_token> tokens(token_count);
    if (llama_tokenize(vocab, formatted_prompt.c_str(), formatted_prompt.size(), tokens.data(), token_count, true, true) < 0 ||
        !decode_tokens(tokens)) {
        return env->NewStringUTF("处理输入失败，请重试。");
    }

    std::string output;
    std::string pending;
    for (int32_t i = 0; i < max_output_tokens; ++i) {
        const llama_token token = llama_sampler_sample(sampler, context, -1);
        llama_sampler_accept(sampler, token);
        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }
        char piece[256];
        const int32_t size = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (size < 0) {
            break;
        }
        pending.append(piece, size);
        llama_batch_ext * batch = llama_batch_ext_init(context);
        const int32_t index = llama_batch_ext_add_token(batch, 0, token);
        if (index < 0) {
            llama_batch_ext_free(batch);
            break;
        }
        const llama_pos position = static_cast<llama_pos>(tokens.size() + i);
        llama_batch_ext_set_pos(batch, index, &position);
        llama_batch_ext_set_output_logits(batch, index, true);
        const int result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch);
        llama_batch_ext_free(batch);
        if (result != 0) {
            break;
        }
        if (is_complete_utf8(pending)) {
            output += pending;
            pending.clear();
        }
    }
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_org_offlinetranslator_llama_LocalTranslator_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(native_mutex);
    free_model();
    llama_backend_free();
}
