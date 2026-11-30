package com.example.bookmanagement;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:application-context-tests;DB_CLOSE_DELAY=-1",
		"logging.file.name="
})
class BookManagementApplicationTests {

	@Test
	void contextLoads() {
	}

}
