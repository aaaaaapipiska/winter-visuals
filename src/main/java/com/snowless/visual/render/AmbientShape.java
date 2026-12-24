package com.snowless.visual.render;

/** Shared triangle silhouettes for world particles and wardrobe previews. */
public final class AmbientShape {
    public static final int SNOW=0, PETALS=1, STARS=2, FLUFF=3, HEARTS=4;
    private static final float[] FLAKE=flake(), PETAL=outline(false), HEART=outline(true);
    private AmbientShape() {}

    public static float[] mesh(int style) {
        return style==SNOW ? FLAKE : style==PETALS ? PETAL : HEART;
    }

    public static int tint(int style,int accent,float warmth) {
        int base=style==SNOW ? 0xD6EFFF : style==HEARTS ? 0xFF809F : 0xFF986E;
        int other=style==SNOW ? 0xFFFFFF : style==HEARTS ? 0xFFB5CD : 0xFFD49D;
        int color=0xff000000;
        for(int shift=0;shift<=16;shift+=8) {
            float a=(base>>shift)&255, b=(other>>shift)&255;
            color|=Math.round((a+(b-a)*warmth)*.8f+((accent>>shift)&255)*.2f)<<shift;
        }
        return color;
    }

    private static float[] outline(boolean heart) {
        int n=heart ? 32 : 16;
        float[] data=new float[n*6];
        for(int i=0;i<n;i++) {
            for(int j=0;j<2;j++) {
                double angle=(i+j)*Math.PI*2/n;
                double x=Math.sin(angle), y=Math.cos(angle);
                int k=i*6+2+j*2;
                if (heart) {
                    data[k]=(float)(x*x*x);
                    data[k+1]=(float)((13*y-5*Math.cos(2*angle)-2*Math.cos(3*angle)-Math.cos(4*angle)+2)/16);
                } else {
                    data[k]=(float)(x*(.48+.18*y)+.19*y*y);
                    data[k+1]=(float)(y-.16*Math.pow(Math.max(0,y),16));
                }
            }
        }
        return data;
    }

    private static float[] flake() {
        float[] data=new float[6*3*6];
        for(int i=0;i<6;i++) {
            float x=(float)Math.cos(i*Math.PI/3), y=(float)Math.sin(i*Math.PI/3);
            int k=i*18;
            for(int side=-1;side<=1;side++) {
                float root=side==0 ? 0 : .49f, width=side==0 ? .115f : .07f;
                float length=side==0 ? 1f : .72f;
                data[k++]=x*root-y*width; data[k++]=y*root+x*width;
                data[k++]=x*root+y*width; data[k++]=y*root-x*width;
                data[k++]=x*length-y*side*.25f; data[k++]=y*length+x*side*.25f;
            }
        }
        return data;
    }
}
