package com.bbacore.platform.files

import com.bbacore.platform.web.HttpProperties
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException
import software.amazon.awssdk.services.s3.model.CORSRule
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.time.Duration

/**
 * `bba.storage.*` (ADR-0019). [bucket] has no default: the application does not start without one, so a deployment that forgot
 * the file store fails at once instead of at the first upload.
 */
@ConfigurationProperties("bba.storage")
internal data class StorageProperties(
    val bucket: String = "",
    val region: String = "us-east-1",
    /** Outside AWS only: an S3-compatible endpoint (the local stand-in), reached path-style with [accessKey] and [secretKey]. */
    val endpoint: String = "",
    val accessKey: String = "",
    val secretKey: String = "",
    /** Under `dev` and `test` only: create the bucket and its CORS rule (the web's origins, `bba.http.allowed-origins`) at start-up. */
    val createBucket: Boolean = false,
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties::class)
internal class StorageConfiguration {
    private val log = LoggerFactory.getLogger(StorageConfiguration::class.java)

    @Bean(destroyMethod = "close")
    fun s3Client(properties: StorageProperties): S3Client {
        check(properties.bucket.isNotBlank()) { "bba.storage.bucket is required (ADR-0019)" }
        return S3Client
            .builder()
            .region(Region.of(properties.region))
            .credentialsProvider(credentials(properties))
            .serviceConfiguration(serviceConfiguration(properties))
            .httpClient(UrlConnectionHttpClient.create())
            // A confirm reads the files back while it holds the owner's lock (lock_timeout 5 s for the others): a slow store fails the
            // confirm rather than everyone waiting on it (db review of 2026-12-04).
            .overrideConfiguration { it.apiCallTimeout(API_CALL_TIMEOUT).apiCallAttemptTimeout(API_CALL_ATTEMPT_TIMEOUT) }
            .apply { if (properties.endpoint.isNotBlank()) endpointOverride(URI.create(properties.endpoint)) }
            .build()
    }

    @Bean(destroyMethod = "close")
    fun s3Presigner(properties: StorageProperties): S3Presigner =
        S3Presigner
            .builder()
            .region(Region.of(properties.region))
            .credentialsProvider(credentials(properties))
            .serviceConfiguration(serviceConfiguration(properties))
            .apply { if (properties.endpoint.isNotBlank()) endpointOverride(URI.create(properties.endpoint)) }
            .build()

    /** Creates the bucket and its CORS rule where a deployment does not (dev, test); refused under `prod`. */
    @Bean
    fun storageBucket(
        properties: StorageProperties,
        http: HttpProperties,
        s3: S3Client,
        environment: Environment,
    ): StorageBucket {
        if (properties.createBucket) {
            check(!environment.acceptsProfiles(Profiles.of("prod"))) { "bba.storage.create-bucket is for dev and test only" }
            try {
                s3.createBucket { it.bucket(properties.bucket) }
                log.info("Created the bucket {}", properties.bucket)
            } catch (_: BucketAlreadyOwnedByYouException) {
                // created by an earlier start
            } catch (_: BucketAlreadyExistsException) {
                // the same, on a store that answers so
            }
            if (http.allowedOrigins.isNotEmpty()) {
                s3.putBucketCors { request ->
                    request.bucket(properties.bucket).corsConfiguration { cors ->
                        cors.corsRules(
                            CORSRule
                                .builder()
                                .allowedOrigins(http.allowedOrigins)
                                .allowedMethods("PUT", "GET")
                                .allowedHeaders("content-type")
                                .maxAgeSeconds(CORS_MAX_AGE)
                                .build(),
                        )
                    }
                }
            }
        }
        return StorageBucket(properties.bucket)
    }

    private fun credentials(properties: StorageProperties): AwsCredentialsProvider =
        if (properties.endpoint.isBlank()) {
            DefaultCredentialsProvider.builder().build()
        } else {
            StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey, properties.secretKey))
        }

    private fun serviceConfiguration(properties: StorageProperties): S3Configuration =
        S3Configuration.builder().pathStyleAccessEnabled(properties.endpoint.isNotBlank()).build()

    private companion object {
        const val CORS_MAX_AGE = 600
        val API_CALL_TIMEOUT: Duration = Duration.ofSeconds(8)
        val API_CALL_ATTEMPT_TIMEOUT: Duration = Duration.ofSeconds(3)
    }
}

/** The bucket the application writes, once it is known to exist. */
internal data class StorageBucket(
    val name: String,
)
