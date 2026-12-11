package com.pesabook;

import org.springframework.boot.SpringApplication;
import com.pesabook.config.DatabaseUrlEnvironmentPostProcessor;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.metrics.buffering.BufferingApplicationStartup;
import org.springframework.context.ApplicationListener;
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
        SpringApplication app = new SpringApplication(PesabookApplication.class);
        if (System.getenv("STARTUP_TIMING") != null) {
            BufferingApplicationStartup startup = new BufferingApplicationStartup(10_000);
            app.setApplicationStartup(startup);
            app.addListeners((ApplicationListener<ApplicationReadyEvent>) e -> StartupReport.log(startup));
        }
        app.run(args);
    }
}
