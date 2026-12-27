package com.tomatolive.config;

import com.tomatolive.auth.Role;
import com.tomatolive.auth.User;
import com.tomatolive.auth.UserRepository;
import com.tomatolive.restaurant.MenuItem;
import com.tomatolive.restaurant.MenuItemRepository;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Component
public class SeedDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedDataRunner.class);

    private final AppProperties props;
    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final LocationStore locationStore;
    private final PasswordEncoder passwordEncoder;

    public SeedDataRunner(AppProperties props,
                          UserRepository userRepository,
                          RestaurantRepository restaurantRepository,
                          MenuItemRepository menuItemRepository,
                          RiderRepository riderRepository,
                          LocationStore locationStore,
                          PasswordEncoder passwordEncoder) {
        this.props = props;
        this.userRepository = userRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!props.seed().enabled()) {
            return;
        }
        if (userRepository.existsByEmailIgnoreCase("customer@tomatolive.app")) {
            return;
        }

        log.info("Seeding Tomato Live demo restaurants, menus, riders, and accounts...");
        String demoHash = passwordEncoder.encode("Tomato123!");
        Instant now = Instant.now();

        // Core demo accounts
        userRepository.save(User.create("customer@tomatolive.app", demoHash, "Aarav Sharma", Role.CUSTOMER, "+91-9000011111"));
        userRepository.save(User.create("admin@tomatolive.app", demoHash, "Ops Commander", Role.ADMIN, "+91-9000099999"));

        // Restaurants around HITEC City, Hyderabad (matches official eval center 17.4483, 78.3915)
        seedRestaurant("restaurant@tomatolive.app", "Deccan Flame Kitchen", "Hyderabadi, Biryani",
                "Slow-cooked dum biryanis, smoky kebabs, and heritage curries.",
                "https://images.unsplash.com/photo-1563379091339-03b21ab4a4f8?w=900&q=80",
                "4.70", 16, "29.00", "Madhapur Main Rd, HITEC City", 17.4483, 78.3915, demoHash,
                List.of(
                        item("Hyderabadi Chicken Dum Biryani", "Aged basmati layered with saffron chicken and mirchi ka salan", "Biryani", "299.00", false, "https://images.unsplash.com/photo-1563379091339-03b21ab4a4f8?w=600&q=80"),
                        item("Paneer Tikka Biryani", "Char-grilled cottage cheese tossed with fragrant masala rice", "Biryani", "269.00", true, "https://images.unsplash.com/photo-1631515243349-e0cb75fb8d3a?w=600&q=80"),
                        item("Smoky Butter Chicken", "Velvety tomato-cashew gravy with tandoori chicken", "Curries", "329.00", false, "https://images.unsplash.com/photo-1603894584373-5ac82b2ae398?w=600&q=80"),
                        item("Garlic Butter Naan Basket", "Two blistered clay-oven naans brushed with herb butter", "Breads", "119.00", true, "https://images.unsplash.com/photo-1601050690597-df0568f70950?w=600&q=80")
                ));

        seedRestaurant("pizzeria@tomatolive.app", "Forno Rosso Woodfire", "Italian, Pizza",
                "48-hour fermented Neapolitan pizzas baked at 480°C.",
                "https://images.unsplash.com/photo-1574071318508-1cdbab80d002?w=900&q=80",
                "4.60", 14, "35.00", "Cyber Towers Lane, Hyderabad", 17.4508, 78.3812, demoHash,
                List.of(
                        item("Margherita Verace", "San Marzano tomatoes, fior di latte, fresh basil & EVOO", "Pizza", "349.00", true, "https://images.unsplash.com/photo-1574071318508-1cdbab80d002?w=600&q=80"),
                        item("Smoked Pepperoni & Chili Honey", "Crispy pepperoni cups with wildflower hot honey", "Pizza", "449.00", false, "https://images.unsplash.com/photo-1628840042765-356cda07504e?w=600&q=80"),
                        item("Truffle Mushroom Tagliatelle", "Silky handmade pasta with roasted cremini & parmesan", "Pasta", "389.00", true, "https://images.unsplash.com/photo-1621996346565-e3dbc646d9a9?w=600&q=80"),
                        item("Classic Tiramisu Cup", "Espresso-soaked savoiardi layered with mascarpone cream", "Dessert", "199.00", true, "https://images.unsplash.com/photo-1571877227200-a0d98ea607e9?w=600&q=80")
                ));

        seedRestaurant("burger@tomatolive.app", "Smash & Sear Diner", "Burgers, Fast Food",
                "Crisp-edged double smash burgers, loaded fries, and thick shakes.",
                "https://images.unsplash.com/photo-1568901346375-23c9450c58cd?w=900&q=80",
                "4.50", 12, "25.00", "Jubilee Enclave, HITEC City", 17.4552, 78.3879, demoHash,
                List.of(
                        item("Double Tomato Smash Burger", "Caramelized onions, cheddar melt, house smoky aioli", "Burgers", "279.00", false, "https://images.unsplash.com/photo-1568901346375-23c9450c58cd?w=600&q=80"),
                        item("Crispy Peri-Peri Paneer Burger", "Golden herb-crusted paneer patty with slaw", "Burgers", "249.00", true, "https://images.unsplash.com/photo-1550547660-d9450f859349?w=600&q=80"),
                        item("Truffle Parmesan Fries", "Skin-on golden fries tossed in garlic & parmesan", "Sides", "159.00", true, "https://images.unsplash.com/photo-1573080496219-bb080dd4f877?w=600&q=80")
                ));

        seedRestaurant("asian@tomatolive.app", "Wok & Broth Studio", "Asian, Noodles",
                "Hand-pulled ramen bowls, fiery Schezwan woks, and steamed dim sum.",
                "https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=900&q=80",
                "4.80", 17, "30.00", "Kondapur Cross, Hyderabad", 17.4415, 78.3788, demoHash,
                List.of(
                        item("Spicy Miso Chicken Ramen", "Rich sesame miso broth, ajitama egg, scallions, nori", "Ramen", "379.00", false, "https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600&q=80"),
                        item("Crystal Vegetable Dim Sum", "Six translucent dumplings with chili garlic oil", "Starters", "229.00", true, "https://images.unsplash.com/photo-1496116218417-1a781b1c416c?w=600&q=80"),
                        item("Chili Garlic Hakka Noodles", "High-flame wok noodles with charred peppers", "Noodles", "249.00", true, "https://images.unsplash.com/photo-1612929633738-8fe44f7ec841?w=600&q=80")
                ));

        // Demo riders positioned around HITEC City
        seedRider("rider@tomatolive.app", "Karthik Verma", 17.4491, 78.3902, 2, demoHash, now);
        seedRider("rider2@tomatolive.app", "Neha Reddy", 17.4521, 78.3845, 2, demoHash, now);
        seedRider("rider3@tomatolive.app", "Rohan Nair", 17.4445, 78.3830, 2, demoHash, now);
        seedRider("rider4@tomatolive.app", "Priya Menon", 17.4560, 78.3945, 2, demoHash, now);

        log.info("Tomato Live demo seed complete.");
    }

    private void seedRestaurant(String email, String name, String cuisine, String description,
                                String imageUrl, String rating, int prepMin, String fee,
                                String address, double lat, double lng, String hash,
                                List<SeedItem> items) {
        User owner = userRepository.save(User.create(email, hash, name + " Manager", Role.RESTAURANT, "+91-9000022222"));
        Restaurant rest = restaurantRepository.save(Restaurant.create(
                owner.getId(), name, cuisine, description, imageUrl,
                new BigDecimal(rating), prepMin, new BigDecimal(fee), address, lat, lng));
        for (SeedItem si : items) {
            menuItemRepository.save(MenuItem.create(
                    rest.getId(), si.name, si.desc, si.category, new BigDecimal(si.price), si.img, si.veg));
        }
    }

    private void seedRider(String email, String name, double lat, double lng, int capacity, String hash, Instant now) {
        User u = userRepository.save(User.create(email, hash, name, Role.RIDER, "+91-9000033333"));
        Rider r = Rider.create(u.getId(), name, "BIKE", capacity);
        r.updateSnapshot(lat, lng, true, now);
        r = riderRepository.save(r);
        locationStore.updateLocation(r.getId(), lat, lng, true, now);
    }

    private SeedItem item(String name, String desc, String category, String price, boolean veg, String img) {
        return new SeedItem(name, desc, category, price, veg, img);
    }

    private record SeedItem(String name, String desc, String category, String price, boolean veg, String img) {}
}
