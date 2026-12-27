package com.tomatolive.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.auth.JwtService;
import com.tomatolive.auth.Role;
import com.tomatolive.auth.User;
import com.tomatolive.auth.UserRepository;
import com.tomatolive.common.BusinessException;
import com.tomatolive.config.AppProperties;
import com.tomatolive.restaurant.MenuItem;
import com.tomatolive.restaurant.MenuItemRepository;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

@Service
public class EvalService {

    private final AppProperties props;
    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final LocationStore locationStore;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final Random random = new Random();

    public EvalService(AppProperties props,
                       UserRepository userRepository,
                       RestaurantRepository restaurantRepository,
                       MenuItemRepository menuItemRepository,
                       RiderRepository riderRepository,
                       LocationStore locationStore,
                       JwtService jwtService,
                       PasswordEncoder passwordEncoder) {
        this.props = props;
        this.userRepository = userRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public EvalActorsResponse provisionActors(EvalActorsRequest req) {
        if (!props.eval().enabled()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "EVAL_DISABLED",
                    "Evaluation actor provisioning is disabled on this deployment.");
        }
        int riderCount = clamp(req.riders(), 0, 500);
        int restCount = clamp(req.restaurants(), 0, 100);
        int custCount = clamp(req.customers(), 0, 200);
        int capacity = req.riderCapacity() != null ? clamp(req.riderCapacity(), 1, 10) : 2;
        double baseLat = req.near() != null ? req.near().lat() : 17.4483;
        double baseLng = req.near() != null ? req.near().lng() : 78.3915;

        String batchTag = UUID.randomUUID().toString().substring(0, 8);
        String defaultHash = passwordEncoder.encode("EvalPass123!");
        Instant now = Instant.now();

        List<EvalRider> riders = new ArrayList<>(riderCount);
        for (int i = 0; i < riderCount; i++) {
            User u = userRepository.save(User.create(
                    "eval.rider." + batchTag + "." + i + "@tomatolive.test",
                    defaultHash, "Eval Rider " + i, Role.RIDER, null));
            Rider r = Rider.create(u.getId(), "Eval Rider " + i, "BIKE", capacity);
            double rLat = baseLat + (random.nextDouble() - 0.5) * 0.02;
            double rLng = baseLng + (random.nextDouble() - 0.5) * 0.02;
            r.updateSnapshot(rLat, rLng, true, now);
            r = riderRepository.save(r);
            locationStore.updateLocation(r.getId(), rLat, rLng, true, now);
            String token = jwtService.generateToken(u, r.getId());
            riders.add(new EvalRider(r.getId(), token, r.getCapacity()));
        }

        List<EvalActor> restaurants = new ArrayList<>(restCount);
        for (int i = 0; i < restCount; i++) {
            User u = userRepository.save(User.create(
                    "eval.rest." + batchTag + "." + i + "@tomatolive.test",
                    defaultHash, "Eval Restaurant " + i, Role.RESTAURANT, null));
            double lat = baseLat + (random.nextDouble() - 0.5) * 0.015;
            double lng = baseLng + (random.nextDouble() - 0.5) * 0.015;
            Restaurant rest = restaurantRepository.save(Restaurant.create(
                    u.getId(), "Eval Kitchen " + i, "Indian", "Automated evaluation restaurant",
                    "https://images.unsplash.com/photo-1585937421612-70a008356fbe?w=800&q=80",
                    new BigDecimal("4.60"), 15, new BigDecimal("29.00"),
                    "Near Eval Pin", lat, lng));
            menuItemRepository.save(MenuItem.create(
                    rest.getId(), "Signature Combo", "Default eval dish", "Mains",
                    new BigDecimal("299.00"), null, false));
            String token = jwtService.generateToken(u, rest.getId());
            restaurants.add(new EvalActor(rest.getId(), token));
        }

        List<EvalActor> customers = new ArrayList<>(custCount);
        for (int i = 0; i < custCount; i++) {
            User u = userRepository.save(User.create(
                    "eval.cust." + batchTag + "." + i + "@tomatolive.test",
                    defaultHash, "Eval Customer " + i, Role.CUSTOMER, null));
            String token = jwtService.generateToken(u, u.getId());
            customers.add(new EvalActor(u.getId(), token));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }

    private int clamp(Integer v, int min, int max) {
        int val = v != null ? v : 0;
        return Math.max(min, Math.min(val, max));
    }

    public record NearCoord(double lat, double lng) {}

    public record EvalActorsRequest(
            Integer riders,
            Integer restaurants,
            Integer customers,
            NearCoord near,
            @JsonProperty("rider_capacity") Integer riderCapacity
    ) {}

    public record EvalRider(String id, String token, int capacity) {}
    public record EvalActor(String id, String token) {}

    public record EvalActorsResponse(
            List<EvalRider> riders,
            List<EvalActor> restaurants,
            List<EvalActor> customers
    ) {}
}
