package memberservice.adapter.http

import memberservice.query.GroupClient
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class GroupClientConfiguration {

    @Bean
    fun groupClient(properties: GroupClientProperties): GroupClient =
        RestClientGroupClient.create(properties.baseUrl, properties.connectTimeout, properties.readTimeout)
}
