package com.kakao.actionbase.v2.engine.client.kafka.impl

import com.kakao.actionbase.v2.engine.client.kafka.KafkaClient
import com.kakao.actionbase.v2.engine.client.kafka.KafkaClientFactory
import java.util.Properties

object DefaultKafkaClientFactory : KafkaClientFactory {
    override fun create(properties: Properties): KafkaClient = throw UnsupportedOperationException("The engine shim has no Kafka")
}
