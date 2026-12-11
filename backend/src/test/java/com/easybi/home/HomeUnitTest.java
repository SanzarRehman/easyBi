package com.easybi.home;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HomeUnitTest {

    @Test
    void greetingsFollowTheTimeOfDay() {
        assertThat(HomeService.greeting(4)).isEqualTo("Good evening");
        assertThat(HomeService.greeting(5)).isEqualTo("Good morning");
        assertThat(HomeService.greeting(11)).isEqualTo("Good morning");
        assertThat(HomeService.greeting(12)).isEqualTo("Good afternoon");
        assertThat(HomeService.greeting(17)).isEqualTo("Good afternoon");
        assertThat(HomeService.greeting(18)).isEqualTo("Good evening");
        assertThat(HomeService.greeting(0)).isEqualTo("Good evening");
    }
}
