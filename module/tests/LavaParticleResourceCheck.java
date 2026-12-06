package org.ysm.bedrock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/** Evaluates the generated Bedrock expressions against the Java 1.20.1 lava provider. */
public final class LavaParticleResourceCheck {
    private final double[] randoms=new double[4];
    private final Random launchRandom=new Random(64);
    private int comparisons;

    private PreviewExpression.Value read(JSONArray expressions,int index) throws Exception {
        return PreviewExpression.compile(expressions.getString(index),name->{
            if(name.equals("v.particle_age"))return (t,e)->t;
            if(name.equals("v.particle_lifetime"))return (t,e)->5;
            for(int i=0;i<4;i++)if(name.equals("v.particle_random_"+(i+1))) {
                final int slot=i;
                return (t,e)->randoms[slot];
            }
            return null;
        },launchRandom);
    }

    private void equal(double actual,double expected) {
        if(!(Math.abs(actual-expected)<=0.000002))throw new AssertionError(actual+" != "+expected);
        comparisons++;
    }

    private void check(JSONObject effect) throws Exception {
        JSONObject parts=effect.getJSONObject("components");
        equal(parts.getJSONObject("minecraft:emitter_rate_instant").getInt("num_particles"),10);
        equal(parts.getJSONObject("minecraft:particle_lifetime_expression").getInt("max_lifetime"),5);
        if(parts.has("minecraft:particle_appearance_lighting"))throw new AssertionError("lava dimmed by terrain lighting");
        JSONArray speeds=parts.getJSONArray("minecraft:particle_initial_speed");
        PreviewExpression.Value vx=read(speeds,0),vy=read(speeds,1),vz=read(speeds,2);
        JSONArray size=parts.getJSONObject("minecraft:particle_appearance_billboard").getJSONArray("size");
        PreviewExpression.Value width=read(size,0),height=read(size,1);
        Random samples=new Random(17),vertical=new Random(64);
        for(int sample=0;sample<256;sample++) {
            for(int i=0;i<4;i++)randoms[i]=sample==0?.5:samples.nextFloat();
            double x=2*randoms[0]-1,y=2*randoms[1]-1,z=2*randoms[2]-1;
            double length=Math.sqrt(x*x+y*y+z*z);
            int bits=(int)(randoms[3]*(1<<24));
            double magnitude=.06*(1+((bits>>12)+(bits&4095))/4096.0);
            // Particle normalizes the random direction. Lava then keeps 80% of X/Z
            // and assigns an independent upward speed in [0.05,0.45) blocks per tick.
            equal(vx.at(0,0),length==0?0:20*.8*magnitude*x/length);
            equal(vz.at(0,0),length==0?0:20*.8*magnitude*z/length);
            equal(vy.at(0,0),20*(.05+.4*vertical.nextFloat()));
            for(int tick=0;tick<=100;tick++) {
                double base=.1*(1+randoms[0])*(.2+2*randoms[1]);
                double expected=base*(1-tick*tick/10000.0);
                equal(width.at(tick/20.0,0),expected);
                equal(height.at(tick/20.0,0),expected);
            }
        }
        JSONObject timeline=parts.getJSONObject("minecraft:particle_lifetime_events").getJSONObject("timeline");
        equal(timeline.length(),99);
        for(String key:timeline.keySet()) {
            int age=(int)Math.round(Double.parseDouble(key)*20);
            JSONArray trials=effect.getJSONObject("events").getJSONObject(timeline.getString(key)).getJSONArray("randomize");
            JSONObject smoke=trials.getJSONObject(0).getJSONObject("particle_effect");
            if(!"minecraft:basic_smoke_particle".equals(smoke.getString("effect")) ||
                    !"particle_with_velocity".equals(smoke.getString("type")))throw new AssertionError(key);
            equal(trials.getJSONObject(0).getInt("weight"),100-age);
            equal(trials.getJSONObject(1).getInt("weight"),age);
        }
        System.out.println("PASS "+comparisons+" lava burst, velocity, age, size and smoke comparisons");
    }

    public static void main(String[] args) throws Exception {
        new LavaParticleResourceCheck().check(new JSONObject(Files.readString(Path.of(args[0]))).getJSONObject("particle_effect"));
    }
}
