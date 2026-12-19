package org.springframework.test.web.servlet.request; import org.springframework.test.web.servlet.RequestBuilder; import org.springframework.http.MediaType;
public class MockMvcRequestBuilders { public static Req post(String u){return new Req();} public static Req get(String u){return new Req();}
 public static class Req implements RequestBuilder { public Req header(String n,String v){return this;} public Req contentType(MediaType m){return this;} public Req content(String c){return this;} } }
