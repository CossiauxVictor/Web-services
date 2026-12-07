package fr.ynov.boutique;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccueilController {

    @GetMapping("/")
    public String accueil() {
        return "La boutique est demarree\n";
    }
}
