#include <jni.h>
#include <atomic>
#include <mutex>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <utility>
#include <android/log.h>
#include "llama.h"
#include "greedy.h"
#include "ggml-cpu.h"
extern "C" int studio_init_q4(void);
extern "C" int studio_init_q6(void);
extern "C" int studio_init_small(void);
static std::atomic<bool> stopped{false};
// Only the inference worker sleeps. The UI publishes a short-lived hint,
// never waits on the model lock and never interrupts a decode.
static std::atomic<int64_t> frame_until{0};
static std::mutex pause_mutex;
static std::condition_variable pause_changed;
static int64_t monotonic_ms(){
  using namespace std::chrono;
  return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}
extern "C" JNIEXPORT void JNICALL Java_fr_ialocale_mobile_MainActivity_reserveFrameNative(JNIEnv*,jclass,jint ms){
  frame_until.store(monotonic_ms()+std::clamp((int)ms,0,90),std::memory_order_relaxed);
}
struct FrameBudget {
  int64_t resume_until=0;
  bool streaming=false;
  void yield_for_ui(){
    if(!frame_until.load(std::memory_order_relaxed))return;
    auto now=monotonic_ms();
    if(now<resume_until)return;
    // Sleep until the end of the gesture reservation or cancellation, not
    // every 3 ms. Merge overlapping input hints but always leave time for
    // inference to progress during sustained scrolling.
    // Stay out of the way through a typical drag and its fling. These
    // are ceilings, not sleeps: a single hint expires in at most 90 ms.
    // Even an unbroken succession of gestures leaves compute windows.
    const auto limit=now+(streaming?400:480);
    std::unique_lock<std::mutex> lock(pause_mutex);
    while(now<limit&&!stopped.load()){
      auto deadline=std::min(limit,frame_until.exchange(0,std::memory_order_relaxed));
      if(deadline<=now)break;
      pause_changed.wait_for(lock,std::chrono::milliseconds(deadline-now),
                             []{return stopped.load();});
      now=monotonic_ms();
    }
    resume_until=now+(streaming?4:6);
  }
};
static std::once_flag initialized;
static std::mutex execution;
// The cache owns at most one mmap-backed model, never a KV/context allocation.
// All accesses and destruction are serialized with inference.
using ModelPtr = std::unique_ptr<llama_model,decltype(&llama_model_free)>;
static ModelPtr cached_model(nullptr,llama_model_free);
static std::string cached_key;
static void clear_cache(){
  cached_model.reset();
  cached_key.clear();
}
extern "C" JNIEXPORT void JNICALL Java_fr_ialocale_mobile_MainActivity_releaseNativeCache(JNIEnv*,jclass){
  std::lock_guard<std::mutex> lock(execution);
  if(cached_model) __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","model cache released");
  clear_cache();
}
static void fail(JNIEnv *env, const char *msg) { env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),msg); }
extern "C" JNIEXPORT void JNICALL Java_fr_ialocale_mobile_MainActivity_resetStop(JNIEnv*,jclass){frame_until.store(0);stopped=false;}
extern "C" JNIEXPORT void JNICALL Java_fr_ialocale_mobile_MainActivity_stopNative(JNIEnv*,jclass){
  {
    std::lock_guard<std::mutex> lock(pause_mutex);
    stopped=true;
    frame_until.store(0);
  }
  pause_changed.notify_all();
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_fr_ialocale_mobile_MainActivity_generateNative(JNIEnv *env,jclass,jstring path,jbyteArray input,jint max_tokens,jint threads,jint batch_size,jint poll,jint snapshot_ms,jstring grammar,jstring cache_key,jboolean keep_model,jobject listener) {
  std::lock_guard<std::mutex> lock(execution);
  try {
    if(stopped) throw std::runtime_error("Generation annulee");
    const auto request_start=std::chrono::steady_clock::now();
    std::call_once(initialized, []{
      llama_backend_init();
      // CPU kernels use a private FP16 lookup table initialized separately
      // from llama_backend_init. Populate it before the comparison.
      ggml_cpu_init();
      const bool packed=studio_init_q4()!=0;
      const bool packed6=studio_init_q6()!=0;
      int small=studio_init_small();
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","Small blocks: Q5_0=%d Q8_0=%d",small&1,small>>1);
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","Q6_K kernel: %s",packed6?"verified SIMD":"ggml");
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","Q4_K kernel: %s",packed?"verified SIMD":"ggml");
    });
    const char *raw=env->GetStringUTFChars(path,nullptr);
    if(!raw) return nullptr;
    std::string file(raw); env->ReleaseStringUTFChars(path,raw);
    std::string prompt(env->GetArrayLength(input),'\0');
    env->GetByteArrayRegion(input,0,prompt.size(),reinterpret_cast<jbyte*>(prompt.data()));
    std::string key;
    if(cache_key){
      const char *k=env->GetStringUTFChars(cache_key,nullptr);
      if(!k) return nullptr;
      key.assign(k); env->ReleaseStringUTFChars(cache_key,k);
    }
    ModelPtr model(nullptr,llama_model_free);
    if(keep_model && cached_model && !key.empty() && cached_key==key){
      model=std::move(cached_model);cached_key.clear();
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","model cache hit");
    }else{
      clear_cache();
      auto mp=llama_model_default_params(); mp.n_gpu_layers=0; mp.use_mmap=true;
      model.reset(llama_model_load_from_file(file.c_str(),mp));
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","model load; cache eligible=%d",(int)keep_model);
    }
    if(!model) throw std::runtime_error("Modele GGUF incompatible ou memoire insuffisante");
    if(stopped) throw std::runtime_error("Generation annulee");
    const char *tmpl=llama_model_chat_template(model.get(),nullptr);
    if(tmpl){
      llama_chat_message msg{"user",prompt.c_str()};
      int n=llama_chat_apply_template(tmpl,&msg,1,true,nullptr,0);
      if(n>0 && n<1000000){std::vector<char> b(n+1); int actual=llama_chat_apply_template(tmpl,&msg,1,true,b.data(),b.size()); if(actual>0 && actual<=n) prompt.assign(b.data(),actual);}
    }
    const auto *vocab=llama_model_get_vocab(model.get());
    // The existing prompt limit is also a safe capacity. A negative return
    // means the input does not fit, never truncate it or tokenize it twice.
    std::vector<llama_token> tokens(1800);
    const int n=llama_tokenize(vocab,prompt.data(),prompt.size(),tokens.data(),tokens.size(),true,true);
    if(n<=0) throw std::runtime_error("Prompt vide ou trop long (contexte 2048)");
    tokens.resize(n);
    auto cp=llama_context_default_params();
    cp.n_ctx=2048;
    // Keep a full logical batch, like the last published release. llama.cpp
    // itself partitions the prompt into physical micro-batches; no separate
    // decode per chunk (which would also compute unnecessary interim logits).
    cp.n_batch=2048;
    cp.n_threads=std::clamp((int)threads,1,4);cp.n_threads_batch=cp.n_threads;
    // On a single thread the abort callback can yield only between graph
    // nodes. Smaller prompt tiles shorten one uninterrupted unit of work
    // without changing the context, token budget or logical batch.
    cp.n_ubatch=(uint32_t)std::clamp((int)batch_size,128,256);
    if(cp.n_threads==1)cp.n_ubatch=(listener && snapshot_ms<=166) ? 128u : 256u;
    // Single-thread inference has no secondary threads to preserve. Keep
    // the engine's original internal pool path on constrained devices.
    auto params=ggml_threadpool_params_default(cp.n_threads);
    params.poll=(uint32_t)std::clamp((int)poll,0,10);
    params.prio=GGML_SCHED_PRIO_NORMAL;
    std::unique_ptr<ggml_threadpool,decltype(&ggml_threadpool_free)> pool(nullptr,ggml_threadpool_free);
    if(cp.n_threads>1){
      pool.reset(ggml_threadpool_new(&params));
      if(!pool)throw std::runtime_error("Pool CPU indisponible");
    }
    FrameBudget budget;
    std::unique_ptr<llama_context,decltype(&llama_free)> ctx(llama_init_from_model(model.get(),cp),llama_free);
    if(!ctx) throw std::runtime_error("Contexte non disponible");
    if(pool)llama_attach_threadpool(ctx.get(),pool.get(),nullptr);
    // A single worker may yield between graph nodes during long prefill.
    // With siblings at a barrier, only yield outside llama_decode.
    llama_set_abort_callback(ctx.get(),[](void* data)->bool{
      if(data)static_cast<FrameBudget*>(data)->yield_for_ui();
      return stopped.load();
    },cp.n_threads==1?&budget:nullptr);
    __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","adaptive policy; threads=%d batch=%u ubatch=%u pool=%s poll=%u snapshot_ms=%d",cp.n_threads,cp.n_batch,cp.n_ubatch,pool?"external":"internal",pool?params.poll:0,(int)snapshot_ms);
    const auto prefill_start=std::chrono::steady_clock::now();
    __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","prefill started; prompt_tokens=%zu",tokens.size());
    budget.yield_for_ui();
    if(llama_decode(ctx.get(),llama_batch_get_one(tokens.data(),tokens.size()))!=0)
      throw std::runtime_error(stopped?"Generation annulee":"Echec du calcul initial");
    const auto prefill_ms=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-prefill_start).count();
    __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","prefill finished; prompt_tokens=%zu elapsed_ms=%lld",tokens.size(),(long long)prefill_ms);
    const int vocab_size=llama_vocab_n_tokens(vocab);
    if(vocab_size<=0)throw std::runtime_error("Vocabulaire vide");
    std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(nullptr,llama_sampler_free);
    if(grammar){
      sampler.reset(llama_sampler_chain_init(llama_sampler_chain_default_params()));
      if(!sampler) throw std::runtime_error("Echantillonneur non disponible");
      const char *rules=env->GetStringUTFChars(grammar,nullptr);if(!rules)return nullptr;
      auto *constraint=llama_sampler_init_grammar(vocab,rules,"root");env->ReleaseStringUTFChars(grammar,rules);
      if(!constraint)throw std::runtime_error("Format du média invalide");
      llama_sampler_chain_add(sampler.get(),constraint);
      auto *greedy=llama_sampler_init_greedy();
      if(!greedy) throw std::runtime_error("Echantillonneur non disponible");
      llama_sampler_chain_add(sampler.get(),greedy);
    }
    std::string out;
    out.reserve(4096);
    jmethodID on_chunk=nullptr;
    if(listener){
      jclass cls=env->GetObjectClass(listener);
      if(!cls)return nullptr;
      on_chunk=env->GetMethodID(cls,"onChunk","([B)V");
      env->DeleteLocalRef(cls);
      if(!on_chunk)return nullptr;
    }
    bool sent=false;
    size_t sent_bytes=0;
    int generated_tokens=0, snapshots=0;
    const auto cadence=std::chrono::milliseconds(std::clamp((int)snapshot_ms,64,350));
    auto last=std::chrono::steady_clock::now();
    int limit=std::min({(int)max_tokens,1024,2048-(int)tokens.size()});
    for(int i=0;i<limit && !stopped;i++){
      // Constrained output must run the full stateful sampler. Plain chat
      // only needs greedy selection on the last row, with no candidate copy.
      llama_token token;
      if(sampler){
        token=llama_sampler_sample(sampler.get(),ctx.get(),-1);
      }else{
        const float *logits=llama_get_logits_ith(ctx.get(),-1);
        if(!logits)throw std::runtime_error("Scores de génération indisponibles");
        token=first_max_token(logits,vocab_size);
      }
      if(llama_vocab_is_eog(vocab,token)) break;
      ++generated_tokens;
      char small[256]; int len=llama_token_to_piece(vocab,token,small,sizeof(small),0,false);
      if(len>=0) out.append(small,len);
      else {std::vector<char> buf(-len); len=llama_token_to_piece(vocab,token,buf.data(),buf.size(),0,false); if(len<0) throw std::runtime_error("Token invalide"); out.append(buf.data(),len);}
      // Send the first snapshot immediately. Coalesce subsequent changes
      // according to the policy to reduce allocations and UI layout passes.
      auto now=std::chrono::steady_clock::now();
      if(on_chunk && out.size()>sent_bytes && (!sent || now-last>=cadence)){
        // Do not copy the growing prefix over JNI for each update.
        const auto count=static_cast<jsize>(out.size()-sent_bytes);
        jbyteArray snapshot=env->NewByteArray(count);
        if(!snapshot)return nullptr;
        env->SetByteArrayRegion(snapshot,0,count,reinterpret_cast<const jbyte*>(out.data()+sent_bytes));
        if(!env->ExceptionCheck())env->CallVoidMethod(listener,on_chunk,snapshot);
        env->DeleteLocalRef(snapshot);
        if(env->ExceptionCheck())return nullptr;
        if(!sent){
          auto ms=std::chrono::duration_cast<std::chrono::milliseconds>(now-request_start).count();
          __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","first response snapshot; latency_ms=%lld",(long long)ms);
        }
        ++snapshots;sent=true;sent_bytes=out.size();last=now;
        budget.streaming=true;
      }
      if(i+1<limit)budget.yield_for_ui();
      if(i+1<limit && !stopped && llama_decode(ctx.get(),llama_batch_get_one(&token,1))!=0) throw std::runtime_error(stopped?"Generation annulee":"Echec de la generation");
    }
    if(stopped) throw std::runtime_error("Generation annulee");
    if(out.empty()) throw std::runtime_error("Le modele n'a produit aucun texte");
    jbyteArray result=env->NewByteArray((jsize)out.size());
    if(!result)return nullptr;
    env->SetByteArrayRegion(result,0,(jsize)out.size(),reinterpret_cast<const jbyte*>(out.data()));
    if(env->ExceptionCheck())return nullptr;
    // KV state is never kept between requests. Destroy context and sampler
    // before retaining the model; failed/cancelled requests retain nothing.
    sampler.reset();
    if(pool)llama_detach_threadpool(ctx.get());
    ctx.reset();
    pool.reset();
    if(keep_model && !key.empty()){
      cached_model=std::move(model);cached_key=key;
      __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","model cached");
    }
    auto elapsed=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-request_start).count();
    __android_log_print(ANDROID_LOG_DEBUG,"ClaudeNative","generation finished; tokens=%d elapsed_ms=%lld threads=%d snapshots=%d",generated_tokens,(long long)elapsed,(int)threads,snapshots);
    return result;
  } catch(const std::exception &e){if(!env->ExceptionCheck())fail(env,e.what());return nullptr;}
}
