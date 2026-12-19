package devlogs_api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class DevlogsApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(DevlogsApiApplication.class, args);
	}

}
