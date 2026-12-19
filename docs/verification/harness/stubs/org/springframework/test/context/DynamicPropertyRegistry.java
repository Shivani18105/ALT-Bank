package org.springframework.test.context; public interface DynamicPropertyRegistry { void add(String n, java.util.function.Supplier<Object> s); }
