package io.micrometer.core.instrument;
public abstract class MeterRegistry { public abstract Counter counter(String name, String... tags); }
