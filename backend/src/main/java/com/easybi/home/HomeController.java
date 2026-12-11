package com.easybi.home;

import com.easybi.home.HomeService.HomeView;
import com.easybi.identity.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The home page data for the signed-in user. */
@RestController
public class HomeController {

    private final HomeService home;

    public HomeController(HomeService home) {
        this.home = home;
    }

    @GetMapping("/api/home")
    public HomeView home(@AuthenticationPrincipal AppUser user) {
        return home.home(user);
    }
}
