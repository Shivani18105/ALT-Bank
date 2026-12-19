package net.logstash.logback.argument;
public class StructuredArguments {
  public static Object kv(String k, Object v){ return new Object(){ public String toString(){ return k+"="+v; } }; }
}
