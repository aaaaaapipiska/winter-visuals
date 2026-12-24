package com.snowless.visual.render;

// Clip in player-relative XZ so steps and gaps never stretch the ring vertically.
final class ReachRing {
    interface Sink { void vertex(float x, float z, float alpha); }
    static final int N = 128;
    private final float[] x = new float[N+1], z = new float[N+1];
    private final float[] a = new float[36], b = new float[36];

    ReachRing() {
        for (int i=0; i<N; i++) {
            double angle = 2*Math.PI*i/N;
            x[i]=(float)Math.cos(angle);
            z[i]=(float)Math.sin(angle);
        }
        x[N]=x[0];
        z[N]=z[0];
    }

    void draw(float r, float width, float left, float right, float near, float far, Sink sink) {
        float margin=.101f*width + r*.05f;
        for (int i=0; i<N; i++) {
            float px=x[i]*r, pz=z[i]*r;
            if (px<left-margin || px>right+margin || pz<near-margin || pz>far+margin) continue;
            for (int layer=-1; layer<=1; layer++) {
                float inner=r+width*(layer<0 ? -.10f : layer==0 ? -.022f : .022f);
                float outer=r+width*(layer>0 ? .10f : layer==0 ? .022f : -.022f);
                float ai=layer<0 ? 0 : layer==0 ? 240 : 85;
                float ao=layer>0 ? 0 : layer==0 ? 240 : 85;
                point(0,i,inner,ai);
                point(3,i,outer,ao);
                point(6,i+1,outer,ao);
                point(9,i+1,inner,ai);
                int n=clip(a,b,12,0,left,1);
                n=clip(b,a,n,0,right,-1);
                n=clip(a,b,n,1,near,1);
                n=clip(b,a,n,1,far,-1);
                for (int j=6; j<n; j+=3) {
                    sink.vertex(a[0],a[1],a[2]);
                    sink.vertex(a[j-3],a[j-2],a[j-1]);
                    sink.vertex(a[j],a[j+1],a[j+2]);
                }
            }
        }
    }

    private void point(int j,int i,float r,float alpha) {
        a[j]=x[i]*r;
        a[j+1]=z[i]*r;
        a[j+2]=alpha;
    }

    // Packed triples (x, z, opacity). Interpolate opacity at each cut as well.
    private static int clip(float[] src,float[] dst,int n,int axis,float edge,int sign) {
        int count=0;
        for (int i=0, prev=n-3; i<n; prev=i,i+=3) {
            float u=(src[prev+axis]-edge)*sign, v=(src[i+axis]-edge)*sign;
            if ((u<0 && v>0) || (u>0 && v<0)) {
                float t=u/(u-v);
                for (int k=0;k<3;k++)
                    dst[count++]=src[prev+k]+t*(src[i+k]-src[prev+k]);
            }
            if (v>=0) {
                dst[count++]=src[i];
                dst[count++]=src[i+1];
                dst[count++]=src[i+2];
            }
        }
        return count;
    }
}
