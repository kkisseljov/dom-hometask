package dev.mugloar.backend.infrastructure.persistence;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.type.format.jackson.JacksonJsonFormatMapper;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class HibernateJsonConfiguration {

    @Bean
    HibernatePropertiesCustomizer exactJsonNumbers() {
        // Hibernate copies JSON on merge. Keep the precision of source markers through that round trip.
        var json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        var mapper = new JacksonJsonFormatMapper(json);
        return properties -> properties.put(MappingSettings.JSON_FORMAT_MAPPER, mapper);
    }
}
