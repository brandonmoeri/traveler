package com.traveler.mes.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Injects the signed-in {@link User} into a controller method and checks their role.
 * Whoever is signed in is recorded as the actor, so an engineer doing technician work is recorded as themselves.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Actor {
    /** Roles allowed to call the endpoint. */
    Role[] value();
}
