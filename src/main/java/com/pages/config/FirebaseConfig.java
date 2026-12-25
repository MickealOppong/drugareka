
package com.pages.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

@Configuration
public class FirebaseConfig {

    private static final String FIREBASE_APP_NAME = "kasoa-firebase";

    private static final Logger log =
            LoggerFactory.getLogger(FirebaseConfig.class);

    @Value("${firebase.service-account-json}")
    private String serviceAccountJson;

    @Bean
    public FirebaseApp firebaseApp() throws Exception {

        return FirebaseApp.getApps()
                .stream()
                .filter(app -> FIREBASE_APP_NAME.equals(app.getName()))
                .findFirst()
                .orElseGet(this::initializeFirebaseApp);
    }

    private FirebaseApp initializeFirebaseApp() {

        try (ByteArrayInputStream serviceAccount =
                     new ByteArrayInputStream(
                             serviceAccountJson.getBytes(StandardCharsets.UTF_8))) {

            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(
                            GoogleCredentials.fromStream(serviceAccount)
                    )
                    .build();

            FirebaseApp app =
                    FirebaseApp.initializeApp(options, FIREBASE_APP_NAME);

            log.info(
                    "Firebase Admin SDK initialized successfully: {}",
                    app.getName()
            );

            return app;

        } catch (Exception ex) {

            log.error("Firebase Admin SDK initialization failed.", ex);

            throw new IllegalStateException(
                    "Failed to initialize Firebase Admin SDK.",
                    ex
            );
        }
    }
}
