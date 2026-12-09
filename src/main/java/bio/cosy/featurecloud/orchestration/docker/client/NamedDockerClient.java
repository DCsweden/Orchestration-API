package bio.cosy.featurecloud.orchestration.docker.client;

import jakarta.enterprise.util.Nonbinding;
import jakarta.inject.Qualifier;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

// the Docker client configured under orch.docker."<value>", see DockerRuntimeConfig
@Qualifier
@Documented
@Retention(RUNTIME)
@Target({TYPE, FIELD, METHOD, PARAMETER})
public @interface NamedDockerClient {

    @Nonbinding
    String value() default "";
}
