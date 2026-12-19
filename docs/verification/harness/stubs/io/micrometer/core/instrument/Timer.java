package io.micrometer.core.instrument;
public interface Timer { void record(java.time.Duration d);
 static Builder builder(String n){ return new Builder(){
   public Builder tag(String k,String v){return this;} public Builder publishPercentileHistogram(){return this;}
   public Timer register(MeterRegistry r){ return d -> {}; } }; }
 interface Builder { Builder tag(String k,String v); Builder publishPercentileHistogram(); Timer register(MeterRegistry r);} }
