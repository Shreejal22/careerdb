package com.careerdb.auth;

import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.GoogleLoginRequest;
import com.careerdb.auth.dto.LoginRequest;
import com.careerdb.auth.dto.RegisterRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final GoogleIdTokenVerifier googleVerifier;
    private final long expirationMs;

    public AuthService(
            AppUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            GoogleIdTokenVerifier googleVerifier,
            @Value("${jwt.expiration:86400000}") long expirationMs
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.googleVerifier = googleVerifier;
        this.expirationMs = expirationMs;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase();
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }

        AppUser user = AppUser.builder()
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .role("USER")
                .emailVerified(false)
                .build();

        user = userRepository.save(user);

        String token = jwtService.generateToken(user);
        return buildAuthResponse(token, user);
    }

    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase();
        AppUser user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password"));

        if (user.getPasswordHash() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account uses Google sign-in");
        }
        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        String token = jwtService.generateToken(user);
        return buildAuthResponse(token, user);
    }

    /** Signs in with Google, creating the account on first use or linking an existing account with the same email. */
    @Transactional
    public AuthResponse googleLogin(GoogleLoginRequest request) {
        if (!googleVerifier.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Google sign-in is not configured");
        }
        GoogleIdTokenVerifier.GoogleIdentity identity = googleVerifier.verify(request.getCredential())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google sign-in failed"));
        String normalizedEmail = identity.email().trim().toLowerCase();

        AppUser user = userRepository.findByGoogleSub(identity.subject())
                .or(() -> userRepository.findByEmail(normalizedEmail))
                .orElseGet(() -> AppUser.builder()
                        .email(normalizedEmail)
                        .role("USER")
                        .build());
        if (user.getGoogleSub() != null && !user.getGoogleSub().equals(identity.subject())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This email is linked to a different Google account");
        }
        if (user.getGoogleSub() == null) {
            if (!user.isEmailVerified()) {
                // Nobody proved they owned this email when the password was set; drop it now that Google has
                user.setPasswordHash(null);
            }
            user.setGoogleSub(identity.subject());
        }
        user.setEmailVerified(true);
        user = userRepository.save(user);

        String token = jwtService.generateToken(user);
        return buildAuthResponse(token, user);
    }

    public boolean isGoogleSignInEnabled() {
        return googleVerifier.isConfigured();
    }

    public String googleClientId() {
        return googleVerifier.clientId();
    }

    public AuthResponse.UserDto getCurrentUser(UserPrincipal principal) {
        AppUser user = userRepository.findById(principal.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        return toUserDto(user);
    }

    private AuthResponse buildAuthResponse(String token, AppUser user) {
        return AuthResponse.builder()
                .accessToken(token)
                .tokenType("Bearer")
                .expiresIn(expirationMs / 1000)
                .user(toUserDto(user))
                .build();
    }

    private AuthResponse.UserDto toUserDto(AppUser user) {
        return AuthResponse.UserDto.builder()
                .id(user.getId())
                .email(user.getEmail())
                .role(user.getRole())
                .emailVerified(user.isEmailVerified())
                .build();
    }
}
