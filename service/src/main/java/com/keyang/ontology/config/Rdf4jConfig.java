package com.keyang.ontology.config;

import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class Rdf4jConfig {
    @Bean(destroyMethod = "shutDown")
    public Repository repository() {
        Repository repository = new SailRepository(new MemoryStore());
        repository.init();
        return repository;
    }

    @Bean
    public SimpleValueFactory valueFactory() {
        return SimpleValueFactory.getInstance();
    }
}
