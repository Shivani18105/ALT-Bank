package org.springframework.test.context; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface TestPropertySource { String[] properties() default {}; }
