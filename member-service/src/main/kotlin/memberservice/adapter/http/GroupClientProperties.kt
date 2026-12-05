package memberservice.adapter.http

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("group")
data class GroupClientProperties(
    val baseUrl: String,
    val connectTimeout: Duration,
    val readTimeout: Duration,
)
