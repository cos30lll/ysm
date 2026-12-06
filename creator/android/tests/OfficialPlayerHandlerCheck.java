import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import java.util.zip.*;

/** Compile every original init/update event on the installed Android author runtime. */
public final class OfficialPlayerHandlerCheck {
    public static void main(String[] args) throws Exception {
        int count=0;
        java.lang.reflect.Method compiler=Class.forName("org.ysm.creator.PlayerHandlerCompiler")
                .getMethod("compile",String.class,String.class,Function.class,BiFunction.class);
        try(ZipFile file=new ZipFile(args[0])) {
            Enumeration<? extends ZipEntry> list=file.entries();
            while(list.hasMoreElements()) {
                ZipEntry entry=list.nextElement();
                if(!entry.getName().matches(".+@player_(init|update)\\.molang"))continue;
                String source;
                try(InputStream input=file.getInputStream(entry); ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                    byte[] buffer=new byte[4096];
                    for(int n;(n=input.read(buffer))!=-1;)bytes.write(buffer,0,n);
                    source=new String(bytes.toByteArray(),StandardCharsets.UTF_8).replace("\uFEFF","");
                }
                Function<String,String[]> spring=request->new String[]{"0.0"};
                BiFunction<String,String,String> bone=(name,axis)->"0.0";
                String[] lines=(String[])compiler.invoke(null,source,entry.getName(),spring,bone);
                if(lines.length==0)throw new AssertionError(entry.getName());
                count++;
            }
        }
        if(count!=35)throw new AssertionError(count);
        System.out.println("PASS 35 original player_init/player_update events compiled on Android ART");
    }
}
