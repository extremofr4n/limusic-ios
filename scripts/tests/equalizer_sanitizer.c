/* SPDX-License-Identifier: GPL-3.0-only */
#include "LiEqualizerDSP.h"
#include <assert.h>
#include <math.h>
int main(void) {
    LiEqualizerDSP *d=LiEQCreate(); assert(d); LiEQRetain(d); LiEQRelease(d);
    assert(LiEQPrepare(d,48000,8));
    for(int curve=0;curve<20;curve++) {
        double gains[10]; for(int b=0;b<10;b++) gains[b]=((b+curve)%2)?60:-60;
        LiEQConfigure(d,gains,curve%2?40:-40); LiEQPrepare(d,48000,8);
        LiEQSetLoudness(d,curve%3==0?0.1:(curve%3==1?2.0:NAN));
        LiEQBeginBuffer(d);
        for(int frame=0;frame<2000;frame++) {
            float samples[8]; for(unsigned c=0;c<8;c++) samples[c]=(float)sin(frame*.1+c);
            LiEQProcessFrame(d,samples,8);
            for(unsigned c=0;c<8;c++) assert(isfinite(samples[c]) && samples[c]>=-1 && samples[c]<=1);
        }
        LiEQCountFrames(d,2000);
    }
    /* Single-sample path still runs beside frame processing. */
    LiEQConfigure(d,(double[10]){0},0); LiEQPrepare(d,48000,1);
    for(int frame=0;frame<100;frame++) {
        float s=LiEQSample(d,(float)sin(frame*.1),0);
        assert(isfinite(s) && s>=-1 && s<=1);
    }
    assert(LiEQFrames(d)==20*2000);
    assert(!LiEQPrepare(d,48000,9));
    assert(LiEQStatus(d)==-1); LiEQRelease(d); return 0;
}
