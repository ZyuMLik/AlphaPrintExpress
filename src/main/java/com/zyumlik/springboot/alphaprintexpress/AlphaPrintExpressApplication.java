package com.zyumlik.springboot.alphaprintexpress;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import static org.springframework.boot.autoconfigure.EnableAutoConfiguration.ENABLED_OVERRIDE_PROPERTY;

@SpringBootApplication
//@EnableWebMvc
//@AutoConfiguration
//@AutoConfigurationPackage
public class AlphaPrintExpressApplication {

    public static void main(String[] args) {
        SpringApplication.run(AlphaPrintExpressApplication.class, args);
    }

}
