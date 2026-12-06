package org.ysm.bedrock;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Looper;
import java.io.File;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Run against Android SharedPreferences and the production native bit store in app_process64. */
public final class ModelFormCheck {
    private static native boolean access(long hash,long player,long level);
    private static final String ID="8d277798-12ad-4cdc-a336-eee31925b18a";
    private static long key(String name){
        long hash=0xcbf29ce484222325L;
        for(byte b:("ysm:body_"+ID+"_"+name).getBytes(StandardCharsets.US_ASCII))hash=hash*0x100000001b3L^(b&255);
        return hash;
    }
    private static void expect(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        Looper.prepareMainLooper();
        System.load(args[0]);
        File work=Files.createTempDirectory("ysm-body-").toFile();
        try{
            File file=new File(work,"forms.xml");
            Constructor<?> make=Class.forName("android.app.SharedPreferencesImpl").getDeclaredConstructor(File.class,int.class);
            make.setAccessible(true);
            SharedPreferences prefs=(SharedPreferences)make.newInstance(file,0);
            Activity game=new Activity(){
                @Override public SharedPreferences getSharedPreferences(String name,int mode){return prefs;}
            };
            Files.write(new File(work,".ysm-body-form").toPath(),ID.getBytes(StandardCharsets.UTF_8));
            ActorFormState.select(game,work,"author-A");
            expect(!access(key("a"),1,10) && !access(key("b"),1,10));
            expect(access(key("a1"),1,10) && access(key("a"),1,10) && !access(key("b"),1,10));
            expect(access(key("arrow"),1,10) && !access(key("arrow"),2,10) && !access(key("arrow"),1,20));
            expect(access(key("b1"),1,10) && access(key("b"),1,10));
            ActorFormState.select(game,work,"author-A");
            expect(access(key("a"),1,10) && access(key("b"),1,10));
            expect(prefs.getFloat("author-A/"+RoamingAnimationInputs.A,-1)==1 && prefs.getFloat("author-A/"+RoamingAnimationInputs.B,-1)==1);
            ActorFormState.select(game,work,null);
            expect(!access(key("a1"),1,10));
            ActorFormState.select(game,work,"author-B");expect(!access(key("a"),1,10));
            ActorFormState.select(game,work,"author-A");expect(access(key("a"),3,30) && access(key("arrow"),3,30));
            expect(access(key("a0"),3,30) && !access(key("a"),3,30) && !access(key("arrow"),3,30) && access(key("b"),3,30));
            expect(access(key("b0"),3,30) && !access(key("b"),3,30));
            expect(prefs.getFloat("author-A/"+RoamingAnimationInputs.A,-1)==0 && prefs.getFloat("author-A/"+RoamingAnimationInputs.B,-1)==0);
            expect(access(key("a1"),3,30));
            prefs.edit().putFloat("other-source/option",.75f).apply();
            ActorFormState.clear("author-B");expect(access(key("a"),3,30));
            ActorFormState.clear("author-A");expect(!access(key("a"),3,30) && !access(key("arrow"),3,30));
            expect(!prefs.contains("author-A/"+RoamingAnimationInputs.A) && prefs.getFloat("other-source/option",0)==.75f);
            // Ensure the stock implementation completed its asynchronous write before test cleanup.
            expect(prefs.edit().putInt("flush",1).commit() && file.isFile());
            ActorFormState.select(game,work,null);
        }finally{DocumentFiles.remove(work);}
        System.out.println("Actual native a/b keys, selection persistence, owner and world isolation, Android preferences passed.");
        System.exit(0);
    }
}
