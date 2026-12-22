package net.caramel.sk.modules.sentinel.discord;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NameMatcherTest {
	private final NameMatcher matcher = new NameMatcher(List.of("Steve", "Alex_99", "Bob"));

	@Test
	void findsNamesInsideMessagesIgnoringCase() {
		matcher.add("1", "hi, my name is STEVE!");
		matcher.add("2", "ign: alex\\_99");
		assertEquals(new NameMatcher.Result(Map.of("steve", "1", "alex_99", "2"), Map.of()), matcher.result());
	}

	@Test
	void ignoresNamesInsideLongerWords() {
		matcher.add("1", "Steven and Bobby and bob_2");
		assertEquals(new NameMatcher.Result(Map.of(), Map.of()), matcher.result());
	}

	@Test
	void aNameOnItsOwnBeatsAMention() {
		matcher.add("staff", "Steve and Bob are whitelisted");
		matcher.add("1", " steve ");
		matcher.add("2", "Bob");
		assertEquals(new NameMatcher.Result(Map.of("steve", "1", "bob", "2"), Map.of()), matcher.result());
	}

	@Test
	void doesNotGuessBetweenUsersOrNames() {
		matcher.add("1", "Steve");
		matcher.add("2", "Steve");
		matcher.add("3", "please add Bob and Alex_99");
		assertEquals(new NameMatcher.Result(Map.of(),
				Map.of("steve", Set.of("1", "2"), "bob", Set.of("3"), "alex_99", Set.of("3"))), matcher.result());
	}

	@Test
	void aUserWithTheirOwnNameIsNotMatchedToAMentionedOne() {
		matcher.add("1", "Steve");
		matcher.add("1", "can my friend Bob join?");
		assertEquals(new NameMatcher.Result(Map.of("steve", "1"), Map.of("bob", Set.of("1"))), matcher.result());
	}
}
