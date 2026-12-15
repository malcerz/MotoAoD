package pl.motoaod;

/** Relative brightness requests, not measured panel luminance. No system settings writes. */
final class AodBrightness {
    private static final float[] LUX={0,1,5,20,50,100,300,1000,3000,10000,30000};
    private static final float[] LEVEL={.04f,.06f,.10f,.16f,.24f,.32f,.45f,.60f,.76f,.90f,1f};
    static float automatic(float lux){
        if(!Float.isFinite(lux)||lux<0)return .20f;
        for(int i=1;i<LUX.length;i++){
            if(lux<=LUX[i]){
                double t=(Math.log1p(lux)-Math.log1p(LUX[i-1]))/(Math.log1p(LUX[i])-Math.log1p(LUX[i-1]));
                return (float)(LEVEL[i-1]+t*(LEVEL[i]-LEVEL[i-1]));
            }
        }
        return 1f;
    }
    static float scaled(float lux,int percent){
        return Math.max(.005f,Math.min(1f,automatic(lux)*Math.max(10,Math.min(100,percent))/100f));
    }
}
