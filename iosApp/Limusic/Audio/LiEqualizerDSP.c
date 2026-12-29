/* SPDX-License-Identifier: GPL-3.0-only
 * Ported from the extremofr4n/limusic-ios fork of this project, with thanks to Francisco.
 * Same band centres, Q=1.41, peaking filters and preamp semantics as Android.
 * No allocation, I/O or locks in the audio processing functions. Settings are atomic;
 * at most three snapshot attempts per buffer, otherwise retain the last coherent curve.
 * Volume stabilization runs first and only ever turns a song down, like Android's
 * LoudnessAudioProcessor: gain changes within a song ramp over 50 ms, while a new stream takes its
 * gain at once. That gives the equalizer and its preamp headroom instead of clipping at full scale.
 */
#include "LiEqualizerDSP.h"
#include <stdatomic.h>
#include <stdlib.h>
#include <math.h>
#define BANDS 10
#define CHANNELS 8
#define LOUDNESS_RAMP_S 0.05
struct LiEqualizerDSP {
    atomic_int refs, status;
    atomic_uint revision;
    atomic_uint_fast64_t frames;
    _Atomic double requested[BANDS + 1];
    _Atomic double requestedLoudness;
    unsigned applied, channels;
    unsigned rampFrames;
    double rate, preamp, targetPreamp, coefficients[BANDS][5], target[BANDS][5], history[CHANNELS][BANDS][2];
    double loudnessGain, targetLoudness, loudnessStep;
    unsigned loudnessRampFrames;
    int loudnessStarted;
};
static const double centres[BANDS] = {31,62,125,250,500,1000,2000,4000,8000,16000};
static const double pi = 3.14159265358979323846;
LiEqualizerDSP *LiEQCreate(void) {
    LiEqualizerDSP *d = calloc(1, sizeof(*d));
    if (!d) return NULL;
    atomic_init(&d->refs, 1); atomic_init(&d->status, 0);
    atomic_init(&d->revision, 2); atomic_init(&d->frames, 0);
    for (int i=0;i<=BANDS;i++) atomic_init(&d->requested[i], 0);
    atomic_init(&d->requestedLoudness, 1);
    if (!atomic_is_lock_free(&d->requested[0]) || !atomic_is_lock_free(&d->frames) ||
        !atomic_is_lock_free(&d->requestedLoudness)) {
        free(d); return NULL;
    }
    d->preamp=1; d->loudnessGain=1; d->targetLoudness=1; return d;
}
void LiEQRetain(LiEqualizerDSP *d) { if(d) atomic_fetch_add(&d->refs,1); }
void LiEQRelease(LiEqualizerDSP *d) { if(d && atomic_fetch_sub(&d->refs,1)==1) free(d); }
void LiEQConfigure(LiEqualizerDSP *d, const double gains[10], double preamp) {
    if (!d) return;
    /* Serialized writer (native bridge dispatches all updates on main). */
    atomic_fetch_add_explicit(&d->revision,1,memory_order_seq_cst);
    for (int i=0;i<BANDS;i++) atomic_store_explicit(&d->requested[i],isfinite(gains[i])?gains[i]:0,memory_order_seq_cst);
    atomic_store_explicit(&d->requested[BANDS],isfinite(preamp)?preamp:0,memory_order_seq_cst);
    atomic_fetch_add_explicit(&d->revision,1,memory_order_seq_cst);
}
void LiEQSetLoudness(LiEqualizerDSP *d, double gain) {
    if (!d) return;
    if (!isfinite(gain) || gain < 0) gain = 1;
    if (gain > 1) gain = 1;
    atomic_store_explicit(&d->requestedLoudness,gain,memory_order_seq_cst);
}
void LiEQReset(LiEqualizerDSP *d) {
    if (!d) return;
    for(int c=0;c<CHANNELS;c++) for(int b=0;b<BANDS;b++) d->history[c][b][0]=d->history[c][b][1]=0;
    d->loudnessStarted=0;
    d->loudnessGain=1; d->targetLoudness=1; d->loudnessStep=0; d->loudnessRampFrames=0;
}
int LiEQPrepare(LiEqualizerDSP *d, double rate, unsigned channels) {
    if (!d || !isfinite(rate) || rate<8000 || channels<1 || channels>CHANNELS) { if(d) atomic_store(&d->status,-1); return 0; }
    d->rate=rate; d->channels=channels; d->applied=0;
    LiEQReset(d); atomic_store(&d->status,1); LiEQBeginBuffer(d); return 1;
}
void LiEQBeginBuffer(LiEqualizerDSP *d) {
    if (!d || !d->rate) return;
    /* Read even when the equalizer revision did not change: normalization can toggle alone. */
    double target=atomic_load_explicit(&d->requestedLoudness,memory_order_seq_cst);
    if(!isfinite(target) || target<0) target=1;
    if(target>1) target=1;
    if(!d->loudnessStarted) {
        d->loudnessStarted=1;
        d->loudnessGain=target; d->targetLoudness=target;
        d->loudnessStep=0; d->loudnessRampFrames=0;
    } else if(target!=d->targetLoudness) {
        d->targetLoudness=target;
        unsigned frames=(unsigned)(d->rate*LOUDNESS_RAMP_S);
        if(frames<1) frames=1;
        d->loudnessRampFrames=frames;
        d->loudnessStep=(target-d->loudnessGain)/frames;
    }
    unsigned version=atomic_load_explicit(&d->revision,memory_order_seq_cst);
    if (version==d->applied) return;
    double settings[BANDS+1]; int coherent=0;
    for(int attempt=0;attempt<3;attempt++) {
        version=atomic_load_explicit(&d->revision,memory_order_seq_cst);
        if(version & 1) continue;
        for(int i=0;i<=BANDS;i++) settings[i]=atomic_load_explicit(&d->requested[i],memory_order_seq_cst);
        if(version==atomic_load_explicit(&d->revision,memory_order_seq_cst)) { coherent=1; break; }
    }
    if(!coherent) return;
    d->targetPreamp=pow(10, fmax(-120,fmin(60,settings[BANDS]))/20);
    for(int b=0;b<BANDS;b++) {
        double *v=d->target[b];
        double gain=fmax(-60,fmin(60,settings[b]));
        if(centres[b]>=d->rate/2 || gain==0) { v[0]=1; v[1]=v[2]=v[3]=v[4]=0; continue; }
        double a=pow(10,gain/40), w=2*pi*centres[b]/d->rate;
        double alpha=sin(w)/(2*1.41), a0=1+alpha/a;
        v[0]=(1+alpha*a)/a0; v[1]=-2*cos(w)/a0; v[2]=(1-alpha*a)/a0;
        v[3]=-2*cos(w)/a0; v[4]=(1-alpha/a)/a0;
    }
    if(!d->applied) {
        d->preamp=d->targetPreamp;
        for(int b=0;b<BANDS;b++) for(int c=0;c<5;c++) d->coefficients[b][c]=d->target[b][c];
        d->rampFrames=0;
    } else d->rampFrames=(unsigned)(d->rate*0.02); // 20ms coefficient/preamp transition.
    d->applied=version;
}
static void AdvanceLoudness(LiEqualizerDSP *d) {
    if(!d->loudnessRampFrames) return;
    if(--d->loudnessRampFrames==0) d->loudnessGain=d->targetLoudness;
    else d->loudnessGain+=d->loudnessStep;
}
static void AdvanceRamp(LiEqualizerDSP *d) {
    if(!d->rampFrames) return;
    double remaining=d->rampFrames--;
    d->preamp+=(d->targetPreamp-d->preamp)/remaining;
    for(int b=0;b<BANDS;b++) for(int c=0;c<5;c++)
        d->coefficients[b][c]+=(d->target[b][c]-d->coefficients[b][c])/remaining;
}
static double FilterSample(LiEqualizerDSP *d, double value, unsigned channel) {
    double sample=value*d->preamp;
    for(int b=0;b<BANDS;b++) {
        double *v=d->coefficients[b], *h=d->history[channel][b];
        double out=v[0]*sample+h[0];
        h[0]=v[1]*sample-v[3]*out+h[1]; h[1]=v[2]*sample-v[4]*out; sample=out;
    }
    if(!isfinite(sample)) { LiEQReset(d); return 0; }
    return sample;
}
float LiEQSample(LiEqualizerDSP *d, float value, unsigned channel) {
    if(!d || channel>=d->channels || !isfinite(value)) return 0;
    // Called frame-major; update once, then use identical coefficients for all channels.
    if(channel==0) AdvanceRamp(d);
    double sample=FilterSample(d,value,channel);
    return (float)fmax(-1,fmin(1,sample));
}
void LiEQProcessFrame(LiEqualizerDSP *d, float *frame, unsigned channels) {
    if(!d || !frame || channels!=d->channels) return;
    AdvanceRamp(d);
    AdvanceLoudness(d);
    double gain=d->loudnessGain;
    if(!isfinite(gain) || gain<0) gain=1;
    if(gain>1.0) gain=1;
    for(unsigned c=0;c<channels;c++) {
        double value=isfinite(frame[c])?frame[c]:0.0;
        double sample=FilterSample(d,value*gain,c);
        frame[c]=(float)fmax(-1,fmin(1,sample));
    }
}
void LiEQCountFrames(LiEqualizerDSP *d,uint64_t frames) { atomic_fetch_add(&d->frames,frames); }
uint64_t LiEQFrames(LiEqualizerDSP *d) { return d?atomic_load(&d->frames):0; }
int LiEQStatus(LiEqualizerDSP *d) { return d?atomic_load(&d->status):-1; }
void LiEQSetUnsupported(LiEqualizerDSP *d) { if(d) atomic_store(&d->status,-1); }
