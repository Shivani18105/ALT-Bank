package org.springframework.boot.test.context; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface SpringBootTest { String[] properties() default {}; }
