package com.github.fahad_charolia.pulseHook;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PulseHookApplication {

	public static void main(String[] args) {
		SpringApplication.run(PulseHookApplication.class, args);
	}

}
