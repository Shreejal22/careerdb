package com.careerdb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CareerdbApplication {

	public static void main(String[] args) {
		SpringApplication.run(CareerdbApplication.class, args);
	}

}
