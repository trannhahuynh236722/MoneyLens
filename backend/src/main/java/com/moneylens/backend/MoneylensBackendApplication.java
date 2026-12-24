package com.moneylens.backend;

import com.moneylens.backend.config.DpapiSecretAutoLoader;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class MoneylensBackendApplication {

	public static void main(String[] args) {
		DpapiSecretAutoLoader.loadIfMissing();
		SpringApplication.run(MoneylensBackendApplication.class, args);
	}

}
