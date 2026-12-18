package com.egg.conceptsexplorer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ConceptsExplorerApplication {
    public static void main(String[] args) {
        SpringApplication.run(ConceptsExplorerApplication.class, args);
    }
}
