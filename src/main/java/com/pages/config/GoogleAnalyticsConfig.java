package com.pages.config;

import com.google.analytics.data.v1beta.BetaAnalyticsDataClient;
import com.google.analytics.data.v1beta.BetaAnalyticsDataSettings;
import com.google.api.gax.core.FixedCredentialsProvider;
import com.google.auth.oauth2.GoogleCredentials;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
public class GoogleAnalyticsConfig {

    @Value("${google.analytics.credentials}")
    private String credentials;

    @Bean(destroyMethod = "close")
    public BetaAnalyticsDataClient analyticsDataClient()
            throws IOException {

        GoogleCredentials googleCredentials =
                GoogleCredentials.fromStream(
                        new ByteArrayInputStream(
                                credentials.getBytes(StandardCharsets.UTF_8)
                        )
                ).createScoped(
                        "https://www.googleapis.com/auth/analytics.readonly"
                );

        BetaAnalyticsDataSettings settings =
                BetaAnalyticsDataSettings.newBuilder()
                        .setCredentialsProvider(
                                FixedCredentialsProvider.create(googleCredentials)
                        )
                        .build();

        return BetaAnalyticsDataClient.create(settings);
    }
}
