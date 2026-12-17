package com.obddroid.link;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Names the docs/protocol-spec.md test vectors (section 14.3 and the Q-xx rows of 4.7) that a
 * {@code @Test} method asserts, for vectors its method name does not already spell out.
 * {@link SpecVectorCoverageTest} reads it.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Vector {
    /** Vector IDs as the spec writes them, for example {@code "M01-07"}. */
    String[] value();
}
