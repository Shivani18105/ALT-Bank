package io.micrometer.core.instrument;
public interface Counter { void increment(); default double count(){ return 0; } }
