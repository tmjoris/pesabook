package com.pesabook;

import org.springframework.boot.SpringApplication;
import com.pesabook.config.DatabaseUrlEnvironmentPostProcessor;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@ImportRuntimeHints(PesabookApplication.NativeHints.class)
public class PesabookApplication {

    /**
     * What a native image cannot discover by itself: the environment post
     * processor is created by name from spring.factories.
     */
    static class NativeHints implements RuntimeHintsRegistrar {
        @Override
        public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
            hints.reflection().registerType(DatabaseUrlEnvironmentPostProcessor.class,
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS);
        }
    }

    public static void main(String[] args) {
        SpringApplication.run(PesabookApplication.class, args);
    }
}
