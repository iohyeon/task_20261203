package memberservice.adapter.http

import memberservice.query.GroupClient
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration
class GroupClientConfiguration {

    @Bean
    fun groupClient(builder: RestClient.Builder, properties: GroupClientProperties): GroupClient =
        RestClientGroupClient.create(builder, properties.baseUrl, properties.connectTimeout, properties.readTimeout)
}
