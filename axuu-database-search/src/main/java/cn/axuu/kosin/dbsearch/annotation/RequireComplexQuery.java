package cn.axuu.kosin.dbsearch.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequireComplexQuery {

    String position() default  "";

}
