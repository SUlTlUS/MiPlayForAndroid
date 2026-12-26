#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/* Matches #[repr(C)] MiPlayEngineStats in rust/miplay-core/src/session.rs */
typedef struct {
    uint32_t state;
    uint32_t negotiated_encode_type;
    uint32_t negotiated_sample_rate;
    uint32_t negotiated_use_v2;
    uint16_t control_port;
    uint16_t timer_port;
    uint32_t reserved;
    uint64_t access_units;
    uint64_t rtp_frames;
    uint64_t wire_bytes;
    uint64_t history_count;
    int64_t best_rtt_us;
    double drift_ppm;
    uint32_t receiver_latency_ms;
    uint32_t receiver_bitrate_bps;
    uint64_t receiver_rtp_packets;
    uint64_t video_latency_reports;
    uint32_t media_encrypted;
    uint32_t recommended_buffer_ms;
} MiPlayEngineStats;

/* Matches #[repr(C)] DlnaServerStats in rust/miplay-core/src/dlna_http.rs */
typedef struct {
    uint16_t port;
    uint16_t connected;
    uint32_t reserved;
    uint64_t frames_sent;
    uint64_t bytes_sent;
} DlnaServerStats;

/* Rust C ABI exports from libmiplay_core.so */
extern uint32_t miplay_core_version(void);

extern void *miplay_engine_create(
    uint32_t bind_ipv4_be,
    uint32_t advertise_v2,
    uint32_t preference,
    uint64_t initial_time_offset_us
);
extern int32_t miplay_engine_start(
    void *handle,
    uint16_t requested_control_port,
    uint16_t *out_control_port,
    uint16_t *out_timer_port
);
extern int32_t miplay_engine_connect_control(
    void *handle,
    uint32_t receiver_ipv4_be,
    uint16_t control_port
);
extern int32_t miplay_engine_set_aac_eld_supported(const void *handle, uint32_t enabled);
extern int32_t miplay_engine_set_media_encryption(const void *handle, uint32_t enabled);
extern int32_t miplay_engine_push_adts(
    const void *handle,
    const uint8_t *adts_ptr,
    size_t adts_len,
    uint64_t pts_us
);
extern int32_t miplay_engine_push_pcm16(
    const void *handle,
    const uint8_t *pcm_ptr,
    size_t pcm_len,
    uint32_t sample_rate,
    uint64_t pts_us
);
extern int32_t miplay_engine_pause(const void *handle);
extern int32_t miplay_engine_resume(const void *handle);
extern int32_t miplay_engine_set_volume(const void *handle, uint32_t volume);
extern int32_t miplay_engine_get_volume(const void *handle);
extern int32_t miplay_engine_is_paused(const void *handle);
extern int32_t miplay_engine_update_time_offset(const void *handle, uint64_t offset_us);
extern int32_t miplay_engine_send_media_metadata(
    const void *handle,
    const uint8_t *artist_ptr, size_t artist_len,
    const uint8_t *album_ptr, size_t album_len,
    const uint8_t *title_ptr, size_t title_len,
    int32_t duration_ms,
    const uint8_t *source_name_ptr, size_t source_name_len,
    uint32_t volume
);
extern int32_t miplay_engine_get_stats(const void *handle, MiPlayEngineStats *out_stats);
extern int32_t miplay_engine_last_error(
    const void *handle,
    uint8_t *out_buf,
    size_t out_cap,
    size_t *out_len
);
extern int32_t miplay_engine_last_negotiation(
    const void *handle,
    uint8_t *out_buf,
    size_t out_cap,
    size_t *out_len
);
extern void miplay_engine_stop(void *handle);
extern void miplay_engine_destroy(void *handle);

extern void *miplay_dlna_server_create(
    uint32_t bind_ipv4_be,
    uint32_t sample_rate,
    uint16_t channels,
    uint16_t bits_per_sample
);
extern int32_t miplay_dlna_server_start(
    void *handle,
    uint16_t requested_port,
    uint16_t *out_port
);
extern int32_t miplay_dlna_server_push_pcm(
    const void *handle,
    const uint8_t *pcm_ptr,
    size_t pcm_len
);
extern int32_t miplay_dlna_server_get_stats(
    const void *handle,
    DlnaServerStats *out_stats
);
extern void miplay_dlna_server_stop(void *handle);
extern void miplay_dlna_server_destroy(void *handle);

extern int32_t miplay_build_mdns_ptr_query(
    const uint8_t *service_ptr,
    size_t service_len,
    uint8_t *out_buf,
    size_t out_cap,
    size_t *out_len
);
extern int32_t miplay_parse_mdns_response_json(
    const uint8_t *pkt_ptr,
    size_t pkt_len,
    uint8_t *out_buf,
    size_t out_cap,
    size_t *out_len
);
extern int32_t miplay_pcm_route_stereo(
    const uint8_t *in_ptr,
    size_t in_len,
    uint32_t route,
    uint8_t *out_buf,
    size_t out_cap,
    size_t *out_len
);

static jstring read_handle_string(
    JNIEnv *env,
    const void *handle,
    int32_t (*fn)(const void *, uint8_t *, size_t, size_t *)
) {
    if (handle == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    size_t cap = 512;
    uint8_t *buf = (uint8_t *)malloc(cap);
    if (buf == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    size_t out_len = 0;
    int32_t rc = fn(handle, buf, cap - 1, &out_len);
    if (rc == -3 && out_len > 0) {
        size_t new_cap = out_len + 1;
        uint8_t *grown = (uint8_t *)realloc(buf, new_cap);
        if (grown == NULL) {
            free(buf);
            return (*env)->NewStringUTF(env, "");
        }
        buf = grown;
        cap = new_cap;
        rc = fn(handle, buf, cap - 1, &out_len);
    }
    if (rc != 0) {
        free(buf);
        return (*env)->NewStringUTF(env, "");
    }
    buf[out_len] = '\0';
    jstring result = (*env)->NewStringUTF(env, (const char *)buf);
    free(buf);
    return result;
}

/* --- Version --- */

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeCoreVersion(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;
    return (jint)miplay_core_version();
}

/* --- MiPlayStreamEngine --- */

JNIEXPORT jlong JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineCreate(
    JNIEnv *env,
    jobject thiz,
    jint bindIpv4Be,
    jboolean advertiseV2,
    jint preference,
    jlong initialTimeOffsetUs
) {
    (void)env;
    (void)thiz;
    void *handle = miplay_engine_create(
        (uint32_t)bindIpv4Be,
        advertiseV2 ? 1u : 0u,
        (uint32_t)preference,
        (uint64_t)(initialTimeOffsetUs < 0 ? 0 : initialTimeOffsetUs)
    );
    return (jlong)(uintptr_t)handle;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineStart(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jint requestedControlPort,
    jintArray outPorts
) {
    (void)thiz;
    void *ptr = (void *)(uintptr_t)handle;
    if (ptr == NULL || outPorts == NULL || (*env)->GetArrayLength(env, outPorts) < 2) {
        return -1;
    }
    uint16_t ctrl_port = 0;
    uint16_t timer_port = 0;
    int32_t rc = miplay_engine_start(ptr, (uint16_t)requestedControlPort, &ctrl_port, &timer_port);
    if (rc == 0) {
        jint ports[2] = { (jint)ctrl_port, (jint)timer_port };
        (*env)->SetIntArrayRegion(env, outPorts, 0, 2, ports);
    }
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineConnectControl(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jint receiverIpv4Be,
    jint controlPort
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_connect_control(
        (void *)(uintptr_t)handle,
        (uint32_t)receiverIpv4Be,
        (uint16_t)controlPort
    );
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineSetAacEldSupported(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jboolean enabled
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_set_aac_eld_supported(
        (const void *)(uintptr_t)handle,
        enabled ? 1u : 0u
    );
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineSetMediaEncryption(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jboolean enabled
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_set_media_encryption(
        (const void *)(uintptr_t)handle,
        enabled ? 1u : 0u
    );
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEnginePushAdts(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jbyteArray adts,
    jlong ptsUs
) {
    (void)thiz;
    if (adts == NULL) {
        return -1;
    }
    jsize len = (*env)->GetArrayLength(env, adts);
    jbyte *bytes = (*env)->GetByteArrayElements(env, adts, NULL);
    if (bytes == NULL) {
        return -1;
    }
    int32_t rc = miplay_engine_push_adts(
        (const void *)(uintptr_t)handle,
        (const uint8_t *)bytes,
        (size_t)len,
        (uint64_t)(ptsUs < 0 ? 0 : ptsUs)
    );
    (*env)->ReleaseByteArrayElements(env, adts, bytes, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEnginePushPcm16(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jbyteArray pcm,
    jint sampleRate,
    jlong ptsUs
) {
    (void)thiz;
    if (pcm == NULL) {
        return -1;
    }
    jsize len = (*env)->GetArrayLength(env, pcm);
    jbyte *bytes = (*env)->GetByteArrayElements(env, pcm, NULL);
    if (bytes == NULL) {
        return -1;
    }
    int32_t rc = miplay_engine_push_pcm16(
        (const void *)(uintptr_t)handle,
        (const uint8_t *)bytes,
        (size_t)len,
        (uint32_t)sampleRate,
        (uint64_t)(ptsUs < 0 ? 0 : ptsUs)
    );
    (*env)->ReleaseByteArrayElements(env, pcm, bytes, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEnginePause(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_pause((const void *)(uintptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineResume(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_resume((const void *)(uintptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineSetVolume(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jint volume
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_set_volume((const void *)(uintptr_t)handle, (uint32_t)volume);
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineGetVolume(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_get_volume((const void *)(uintptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineIsPaused(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_is_paused((const void *)(uintptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineUpdateTimeOffset(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jlong offsetUs
) {
    (void)env;
    (void)thiz;
    return (jint)miplay_engine_update_time_offset(
        (const void *)(uintptr_t)handle,
        (uint64_t)(offsetUs < 0 ? 0 : offsetUs)
    );
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineSendMediaMetadata(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jstring artist,
    jstring album,
    jstring title,
    jint durationMs,
    jstring sourceName,
    jint volume
) {
    (void)thiz;
    const char *artist_c = artist ? (*env)->GetStringUTFChars(env, artist, NULL) : NULL;
    const char *album_c = album ? (*env)->GetStringUTFChars(env, album, NULL) : NULL;
    const char *title_c = title ? (*env)->GetStringUTFChars(env, title, NULL) : NULL;
    const char *source_c = sourceName ? (*env)->GetStringUTFChars(env, sourceName, NULL) : NULL;

    int32_t rc = miplay_engine_send_media_metadata(
        (const void *)(uintptr_t)handle,
        (const uint8_t *)artist_c, artist_c ? strlen(artist_c) : 0,
        (const uint8_t *)album_c, album_c ? strlen(album_c) : 0,
        (const uint8_t *)title_c, title_c ? strlen(title_c) : 0,
        (int32_t)durationMs,
        (const uint8_t *)source_c, source_c ? strlen(source_c) : 0,
        (uint32_t)(volume < 0 ? 0 : volume)
    );

    if (artist_c) (*env)->ReleaseStringUTFChars(env, artist, artist_c);
    if (album_c) (*env)->ReleaseStringUTFChars(env, album, album_c);
    if (title_c) (*env)->ReleaseStringUTFChars(env, title, title_c);
    if (source_c) (*env)->ReleaseStringUTFChars(env, sourceName, source_c);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineGetStats(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jlongArray outLongs,
    jdoubleArray outDouble
) {
    (void)thiz;
    if (outLongs == NULL || (*env)->GetArrayLength(env, outLongs) < 18) {
        return -1;
    }
    if (outDouble == NULL || (*env)->GetArrayLength(env, outDouble) < 1) {
        return -1;
    }
    MiPlayEngineStats stats;
    memset(&stats, 0, sizeof(stats));
    int32_t rc = miplay_engine_get_stats((const void *)(uintptr_t)handle, &stats);
    if (rc != 0) {
        return (jint)rc;
    }
    jlong longs[18];
    longs[0] = (jlong)stats.state;
    longs[1] = (jlong)stats.negotiated_encode_type;
    longs[2] = (jlong)stats.negotiated_sample_rate;
    longs[3] = (jlong)stats.negotiated_use_v2;
    longs[4] = (jlong)stats.control_port;
    longs[5] = (jlong)stats.timer_port;
    longs[6] = (jlong)stats.reserved;
    longs[7] = (jlong)stats.access_units;
    longs[8] = (jlong)stats.rtp_frames;
    longs[9] = (jlong)stats.wire_bytes;
    longs[10] = (jlong)stats.history_count;
    longs[11] = (jlong)stats.best_rtt_us;
    longs[12] = (jlong)stats.receiver_latency_ms;
    longs[13] = (jlong)stats.receiver_bitrate_bps;
    longs[14] = (jlong)stats.receiver_rtp_packets;
    longs[15] = (jlong)stats.video_latency_reports;
    longs[16] = (jlong)stats.media_encrypted;
    longs[17] = (jlong)stats.recommended_buffer_ms;
    (*env)->SetLongArrayRegion(env, outLongs, 0, 18, longs);

    jdouble drift = (jdouble)stats.drift_ppm;
    (*env)->SetDoubleArrayRegion(env, outDouble, 0, 1, &drift);
    return 0;
}

JNIEXPORT jstring JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineLastError(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)thiz;
    return read_handle_string(env, (const void *)(uintptr_t)handle, miplay_engine_last_error);
}

JNIEXPORT jstring JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineLastNegotiation(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)thiz;
    return read_handle_string(env, (const void *)(uintptr_t)handle, miplay_engine_last_negotiation);
}

JNIEXPORT void JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineStop(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    miplay_engine_stop((void *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeEngineDestroy(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    miplay_engine_destroy((void *)(uintptr_t)handle);
}

/* --- DlnaHttpStreamServer --- */

JNIEXPORT jlong JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaCreate(
    JNIEnv *env,
    jobject thiz,
    jint bindIpv4Be,
    jint sampleRate,
    jint channels,
    jint bitsPerSample
) {
    (void)env;
    (void)thiz;
    void *handle = miplay_dlna_server_create(
        (uint32_t)bindIpv4Be,
        (uint32_t)sampleRate,
        (uint16_t)channels,
        (uint16_t)bitsPerSample
    );
    return (jlong)(uintptr_t)handle;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaStart(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jint requestedPort
) {
    (void)env;
    (void)thiz;
    uint16_t out_port = 0;
    int32_t rc = miplay_dlna_server_start(
        (void *)(uintptr_t)handle,
        (uint16_t)requestedPort,
        &out_port
    );
    if (rc != 0) {
        return (jint)rc;
    }
    return (jint)out_port;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaPushPcm(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jbyteArray pcm
) {
    (void)thiz;
    if (pcm == NULL) {
        return -1;
    }
    jsize len = (*env)->GetArrayLength(env, pcm);
    jbyte *bytes = (*env)->GetByteArrayElements(env, pcm, NULL);
    if (bytes == NULL) {
        return -1;
    }
    int32_t rc = miplay_dlna_server_push_pcm(
        (const void *)(uintptr_t)handle,
        (const uint8_t *)bytes,
        (size_t)len
    );
    (*env)->ReleaseByteArrayElements(env, pcm, bytes, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaGetStats(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jlongArray outLongs
) {
    (void)thiz;
    if (outLongs == NULL || (*env)->GetArrayLength(env, outLongs) < 4) {
        return -1;
    }
    DlnaServerStats stats;
    memset(&stats, 0, sizeof(stats));
    int32_t rc = miplay_dlna_server_get_stats((const void *)(uintptr_t)handle, &stats);
    if (rc != 0) {
        return (jint)rc;
    }
    jlong longs[4];
    longs[0] = (jlong)stats.port;
    longs[1] = (jlong)stats.connected;
    longs[2] = (jlong)stats.frames_sent;
    longs[3] = (jlong)stats.bytes_sent;
    (*env)->SetLongArrayRegion(env, outLongs, 0, 4, longs);
    return 0;
}

JNIEXPORT void JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaStop(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    miplay_dlna_server_stop((void *)(uintptr_t)handle);
}

JNIEXPORT void JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeDlnaDestroy(
    JNIEnv *env,
    jobject thiz,
    jlong handle
) {
    (void)env;
    (void)thiz;
    miplay_dlna_server_destroy((void *)(uintptr_t)handle);
}

/* --- mDNS Discovery & PCM Routing --- */

JNIEXPORT jbyteArray JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeBuildMdnsPtrQuery(
    JNIEnv *env,
    jobject thiz,
    jstring serviceName
) {
    (void)thiz;
    if (serviceName == NULL) {
        return NULL;
    }
    const char *svc = (*env)->GetStringUTFChars(env, serviceName, NULL);
    if (svc == NULL) {
        return NULL;
    }
    size_t svc_len = strlen(svc);
    size_t cap = svc_len + 64;
    if (cap < 128) cap = 128;
    uint8_t *buf = (uint8_t *)malloc(cap);
    if (buf == NULL) {
        (*env)->ReleaseStringUTFChars(env, serviceName, svc);
        return NULL;
    }
    size_t out_len = 0;
    int32_t rc = miplay_build_mdns_ptr_query((const uint8_t *)svc, svc_len, buf, cap, &out_len);
    if (rc == -4 && out_len > 0) {
        uint8_t *grown = (uint8_t *)realloc(buf, out_len);
        if (grown == NULL) {
            free(buf);
            (*env)->ReleaseStringUTFChars(env, serviceName, svc);
            return NULL;
        }
        buf = grown;
        cap = out_len;
        rc = miplay_build_mdns_ptr_query((const uint8_t *)svc, svc_len, buf, cap, &out_len);
    }
    (*env)->ReleaseStringUTFChars(env, serviceName, svc);
    if (rc != 0) {
        free(buf);
        return NULL;
    }
    jbyteArray result = (*env)->NewByteArray(env, (jsize)out_len);
    if (result != NULL) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)out_len, (const jbyte *)buf);
    }
    free(buf);
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativeParseMdnsResponseJson(
    JNIEnv *env,
    jobject thiz,
    jbyteArray packet
) {
    (void)thiz;
    if (packet == NULL) {
        return (*env)->NewStringUTF(env, "[]");
    }
    jsize len = (*env)->GetArrayLength(env, packet);
    jbyte *bytes = (*env)->GetByteArrayElements(env, packet, NULL);
    if (bytes == NULL) {
        return (*env)->NewStringUTF(env, "[]");
    }
    size_t cap = 4096;
    uint8_t *buf = (uint8_t *)malloc(cap);
    if (buf == NULL) {
        (*env)->ReleaseByteArrayElements(env, packet, bytes, JNI_ABORT);
        return (*env)->NewStringUTF(env, "[]");
    }
    size_t out_len = 0;
    int32_t rc = miplay_parse_mdns_response_json(
        (const uint8_t *)bytes,
        (size_t)len,
        buf,
        cap - 1,
        &out_len
    );
    if (rc == -3 && out_len > 0) {
        size_t new_cap = out_len + 1;
        uint8_t *grown = (uint8_t *)realloc(buf, new_cap);
        if (grown == NULL) {
            free(buf);
            (*env)->ReleaseByteArrayElements(env, packet, bytes, JNI_ABORT);
            return (*env)->NewStringUTF(env, "[]");
        }
        buf = grown;
        cap = new_cap;
        rc = miplay_parse_mdns_response_json(
            (const uint8_t *)bytes,
            (size_t)len,
            buf,
            cap - 1,
            &out_len
        );
    }
    (*env)->ReleaseByteArrayElements(env, packet, bytes, JNI_ABORT);
    if (rc != 0) {
        free(buf);
        return (*env)->NewStringUTF(env, "[]");
    }
    buf[out_len] = '\0';
    jstring result = (*env)->NewStringUTF(env, (const char *)buf);
    free(buf);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_com_suitius_dlnacast_miplay_MiPlayRustCore_nativePcmRouteStereo(
    JNIEnv *env,
    jobject thiz,
    jbyteArray pcm,
    jint route
) {
    (void)thiz;
    if (pcm == NULL) {
        return NULL;
    }
    jsize len = (*env)->GetArrayLength(env, pcm);
    jbyte *bytes = (*env)->GetByteArrayElements(env, pcm, NULL);
    if (bytes == NULL) {
        return NULL;
    }
    size_t cap = (size_t)(len > 0 ? len : 4);
    uint8_t *buf = (uint8_t *)malloc(cap);
    if (buf == NULL) {
        (*env)->ReleaseByteArrayElements(env, pcm, bytes, JNI_ABORT);
        return NULL;
    }
    size_t out_len = 0;
    int32_t rc = miplay_pcm_route_stereo(
        (const uint8_t *)bytes,
        (size_t)len,
        (uint32_t)route,
        buf,
        cap,
        &out_len
    );
    if (rc == -3 && out_len > 0) {
        uint8_t *grown = (uint8_t *)realloc(buf, out_len);
        if (grown == NULL) {
            free(buf);
            (*env)->ReleaseByteArrayElements(env, pcm, bytes, JNI_ABORT);
            return NULL;
        }
        buf = grown;
        cap = out_len;
        rc = miplay_pcm_route_stereo(
            (const uint8_t *)bytes,
            (size_t)len,
            (uint32_t)route,
            buf,
            cap,
            &out_len
        );
    }
    (*env)->ReleaseByteArrayElements(env, pcm, bytes, JNI_ABORT);
    if (rc != 0) {
        free(buf);
        return NULL;
    }
    jbyteArray result = (*env)->NewByteArray(env, (jsize)out_len);
    if (result != NULL) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)out_len, (const jbyte *)buf);
    }
    free(buf);
    return result;
}
