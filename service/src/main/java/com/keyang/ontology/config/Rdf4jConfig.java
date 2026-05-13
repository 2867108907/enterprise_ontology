package com.keyang.ontology.config;

import java.io.File;

import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class Rdf4jConfig {
    @Bean(destroyMethod = "shutDown")
    public Repository repository(
            @Value("${semantic.ontologyPath}") String ontologyPath,
            @Value("${semantic.instancesPath}") String instancesPath) throws Exception {
        Repository repository = new SailRepository(new MemoryStore());
        repository.init();

        try (var connection = repository.getConnection()) {
            connection.add(new File(ontologyPath), "", RDFFormat.RDFXML);
            connection.add(new File(instancesPath), "", RDFFormat.TURTLE);
        }

        return repository;
    }

    @Bean
    public SimpleValueFactory valueFactory() {
        return SimpleValueFactory.getInstance();
    }
}
