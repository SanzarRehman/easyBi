package com.easybi;

import org.springframework.boot.SpringApplication;

public class TestEasybiBackendApplication {

	public static void main(String[] args) {
		SpringApplication.from(EasybiBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
