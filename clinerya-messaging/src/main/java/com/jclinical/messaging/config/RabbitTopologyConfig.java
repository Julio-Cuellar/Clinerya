package com.jclinical.messaging.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@Slf4j
public class RabbitTopologyConfig {

    @Bean
    public TopicExchange domainEventsExchange() {
        return new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange domainEventsDeadLetterExchange() {
        return new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    public Jackson2JsonMessageConverter jackson2JsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    /**
     * Plantilla compartida de publicacion (B15, E14). Efectos: activa <i>publisher confirms</i> correlacionados
     * y <i>publisher returns</i> en el {@link CachingConnectionFactory} (si el factory es de otro tipo, debe
     * configurarse igual por propiedades {@code spring.rabbitmq.publisher-confirm-type=correlated} y
     * {@code publisher-returns=true}), y marca la plantilla {@code mandatory}: un mensaje sin cola enlazada
     * se devuelve en vez de descartarse. El callback de returns registra exchange, clave y codigo de
     * respuesta, nunca el cuerpo del mensaje.
     */
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, Jackson2JsonMessageConverter converter) {
        if (connectionFactory instanceof CachingConnectionFactory caching) {
            caching.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            caching.setPublisherReturns(true);
        }
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setMandatory(true);
        template.setReturnsCallback(returned -> log.warn(
                "Mensaje devuelto por el broker sin ruta: exchange={} routingKey={} replyCode={} replyText={}",
                returned.getExchange(), returned.getRoutingKey(), returned.getReplyCode(), returned.getReplyText()));
        return template;
    }
}
