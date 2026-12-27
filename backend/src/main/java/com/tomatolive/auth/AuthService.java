package com.tomatolive.auth;

import com.tomatolive.common.BusinessException;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository,
                       RestaurantRepository restaurantRepository,
                       RiderRepository riderRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.userRepository = userRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest req) {
        if (userRepository.existsByEmailIgnoreCase(req.email())) {
            throw new BusinessException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "An account with this email already exists.");
        }
        Role role = req.role() != null ? req.role() : Role.CUSTOMER;
        if (role == Role.ADMIN) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ADMIN_SELF_REGISTER_DENIED",
                    "ADMIN accounts cannot be self-registered.");
        }

        User user = User.create(req.email(), passwordEncoder.encode(req.password()),
                req.fullName(), role, req.phone());
        userRepository.save(user);

        String actorId = null;
        if (role == Role.RESTAURANT) {
            String restName = req.restaurantName() != null && !req.restaurantName().isBlank()
                    ? req.restaurantName().trim() : req.fullName() + " Kitchen";
            Restaurant rest = Restaurant.create(
                    user.getId(), restName,
                    req.cuisine() != null && !req.cuisine().isBlank() ? req.cuisine() : "Multi-Cuisine",
                    "Freshly prepared meals delivered live.",
                    "https://images.unsplash.com/photo-1504674900247-0877df9cc836?w=900&q=80",
                    new BigDecimal("4.50"), 18, new BigDecimal("29.00"),
                    "HITEC City, Hyderabad",
                    req.lat() != null ? req.lat() : 17.4483,
                    req.lng() != null ? req.lng() : 78.3915
            );
            restaurantRepository.save(rest);
            actorId = rest.getId();
        } else if (role == Role.RIDER) {
            Rider rider = Rider.create(user.getId(), req.fullName(), "BIKE", 2);
            riderRepository.save(rider);
            actorId = rider.getId();
        }

        String token = jwtService.generateToken(user, actorId);
        return new AuthDtos.AuthResponse(token, user.getId(), actorId, user.getEmail(), user.getFullName(), user.getRole());
    }

    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest req) {
        User user = userRepository.findByEmailIgnoreCase(req.email())
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                        "Invalid email or password."));
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                    "Invalid email or password.");
        }
        String actorId = resolveActorId(user);
        String token = jwtService.generateToken(user, actorId);
        return new AuthDtos.AuthResponse(token, user.getId(), actorId, user.getEmail(), user.getFullName(), user.getRole());
    }

    public String resolveActorId(User user) {
        if (user.getRole() == Role.RESTAURANT) {
            return restaurantRepository.findByOwnerUserId(user.getId()).map(Restaurant::getId).orElse(null);
        }
        if (user.getRole() == Role.RIDER) {
            return riderRepository.findByUserId(user.getId()).map(Rider::getId).orElse(null);
        }
        return user.getId();
    }
}
