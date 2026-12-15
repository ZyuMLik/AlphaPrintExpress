package com.zyumlik.springboot.alphaprintexpress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculatorReferenceController;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculatorV2Controller;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculatorV2PageController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.AgencyLaminationTariffController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.SessionContextController;
import com.zyumlik.springboot.alphaprintexpress.service.MyUserDetailService;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfiguration;
import org.springframework.security.config.annotation.web.configurers.AbstractAuthenticationFilterConfigurer;
import org.springframework.security.config.annotation.web.configurers.RememberMeConfigurer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.function.Supplier;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@Import(PaperWritePolicy.class)
public class SecurityConfig {

    @Value("${APE_REMEMBER_ME_KEY}")
    private String rememberMeKey;



    @Bean
    public UserDetailsService userDetailsService() {
        return new MyUserDetailService();

    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            com.zyumlik.springboot.alphaprintexpress.repository.UserRepository repository,
            PaperWritePolicy paperWrites, ObjectMapper json) throws Exception {
        if (paperWrites.protectedEnabled()) {
            http.authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.GET, PaperEditorController.PATH + "/*/delete-preview").hasAuthority("ROLE_SUPER_ADMIN")
                    .requestMatchers(HttpMethod.HEAD, PaperEditorController.PATH + "/*/delete-preview").hasAuthority("ROLE_SUPER_ADMIN")
                    .requestMatchers(HttpMethod.GET, PaperEditorController.PATH + "/*").hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.HEAD, PaperEditorController.PATH + "/*").hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.PUT, PaperEditorController.PATH + "/*").hasAuthority("ROLE_ADMIN")
                    .requestMatchers(HttpMethod.DELETE, PaperEditorController.PATH + "/*").hasAuthority("ROLE_SUPER_ADMIN"));
            http.exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
                    new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                    new AntPathRequestMatcher(PaperEditorController.PATH + "/**")));
        }
        var calculateV2 = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.POST, CalculatorV2Controller.PATH);
        var editAgencyTariff = PathPatternRequestMatcher.withDefaults()
                .matcher(HttpMethod.PUT, AgencyLaminationTariffController.PATH + "/{id}");
        var csrfTokens = new CsrfTokenRequestHandler() {
            private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();

            @Override
            public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
                delegate.handle(request, response, token);
            }

            @Override
            public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
                if (calculateV2.matches(request) && request.getHeader(token.getHeaderName()) == null) {
                    return null;
                }
                return delegate.resolveCsrfTokenValue(request, token);
            }
        };
        var denied = new AccessDeniedHandlerImpl();
        return http.csrf(csrf -> csrf.csrfTokenRequestHandler(csrfTokens))
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, failure) -> {
                    boolean csrfFailure = failure instanceof CsrfException;
                    if (csrfFailure) response.setHeader("X-APE-Request-Error", "csrf");
                    if (editAgencyTariff.matches(request)) {
                        var problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
                        problem.setProperty("code", csrfFailure ? "INVALID_CSRF" : "ACCESS_DENIED");
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                        json.writeValue(response.getOutputStream(), problem);
                        return;
                    }
                    denied.handle(request, response, failure);
                }))
                .addFilterBefore(new AccountLookupFailureFilter(),
                        org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter.class)
                .addFilterAfter(new AccountStateFilter(repository, rememberMeKey),
                        org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter.class)
                .addFilterAfter(new ExpectedAccountFilter(), AccountStateFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(new AndRequestMatcher(
                                new DispatcherTypeRequestMatcher(DispatcherType.ERROR),
                                new AntPathRequestMatcher("/error")))
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/error").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/error").permitAll()
                        .requestMatchers(HttpMethod.GET, SessionContextController.PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, CalculatorV2PageController.PATH,
                                CalculatorReferenceController.CAPABILITIES_PATH,
                                CalculatorReferenceController.PAPER_POSITIONS_PATH).permitAll()
                        .requestMatchers(HttpMethod.HEAD, CalculatorV2PageController.PATH,
                                CalculatorReferenceController.CAPABILITIES_PATH,
                                CalculatorReferenceController.PAPER_POSITIONS_PATH).permitAll()
                        .requestMatchers(calculateV2).permitAll()

                        .requestMatchers(HttpMethod.GET,
                                "/", "/papers", "/papersKrilova", "/papersMarksa", "/searchPapers",
                                "/prices", "/calculatorCutting", "/calculatorCuttingResult",
                                "/calculatorPrices", "/calculatorPricesResult",
                                "/calculatorPricesBrochures", "/calculatorPricesResultBrochures",
                                "/plotterCircles", "/aboutCompany", "/clicker",
                                "/api/papers", "/api/papers/*",
                                "/api/plotterCircles", "/api/plotterCircles/*",
                                "/addUser")
                        .permitAll()
                        .requestMatchers(HttpMethod.HEAD,
                                "/", "/papers", "/papersKrilova", "/papersMarksa", "/searchPapers",
                                "/prices", "/calculatorCutting", "/calculatorCuttingResult",
                                "/calculatorPrices", "/calculatorPricesResult",
                                "/calculatorPricesBrochures", "/calculatorPricesResultBrochures",
                                "/plotterCircles", "/aboutCompany", "/clicker",
                                "/api/papers", "/api/papers/*",
                                "/api/plotterCircles", "/api/plotterCircles/*",
                                "/addUser")
                        .permitAll()

                        .requestMatchers(HttpMethod.GET,
                                "/favicon.ico", "/favicon/**", "/css/**", "/js/**", "/img/**", "/webjars/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.HEAD,
                                "/favicon.ico", "/favicon/**", "/css/**", "/js/**", "/img/**", "/webjars/**")
                        .permitAll()

                        .requestMatchers(HttpMethod.POST,
                                "/saveUser", "/calculatorPricesResult", "/calculatorPricesResultBrochures",
                                "/api/calculatorPricesResult", "/api/plotterCirclesDiameter")
                        .permitAll()

                        .requestMatchers(HttpMethod.GET, "/login", "/logout").permitAll()
                        .requestMatchers(HttpMethod.POST, "/login", "/logout").permitAll()

                        .requestMatchers(HttpMethod.GET,
                                "/addNewPaper", "/addNewPaperMarksa",
                                "/priceOfPrintingEditing", "/paperPricesEditing", "/addPaperPrices",
                                "/pricesForEnvelopesEditing", "/addPricesForEnvelopes",
                                "/priceOfLaminationEditing", "/addPriceOfLamination",
                                "/postPrintingProcessingPricesEditing", "/addPostPrintingProcessingPrices")
                        .hasAuthority("ROLE_ADMIN")
                        .requestMatchers(HttpMethod.HEAD,
                                "/addNewPaper", "/addNewPaperMarksa",
                                "/priceOfPrintingEditing", "/paperPricesEditing", "/addPaperPrices",
                                "/pricesForEnvelopesEditing", "/addPricesForEnvelopes",
                                "/priceOfLaminationEditing", "/addPriceOfLamination",
                                "/postPrintingProcessingPricesEditing", "/addPostPrintingProcessingPrices")
                        .hasAuthority("ROLE_ADMIN")
                        .requestMatchers(HttpMethod.POST,
                                "/savePaper", "/priceOfPrintingEditingSave", "/paperPricesEditingSave",
                                "/pricesForEnvelopesSave", "/priceOfLaminationSave",
                                "/postPrintingProcessingPricesEditingSave")
                        .hasAuthority("ROLE_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/papers", "/api/plotterCircles")
                        .hasAuthority("ROLE_ADMIN")
                        .requestMatchers(editAgencyTariff)
                        .hasAuthority("ROLE_ADMIN")

                        .requestMatchers(HttpMethod.GET, "/adminPanel", "/userEditing", "/updatePaper")
                        .hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.HEAD, "/adminPanel", "/userEditing", "/updatePaper")
                        .hasAuthority("ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/saveEditUser", "/deleteUser", "/deletePaper")
                        .hasAuthority("ROLE_SUPER_ADMIN")

                        .requestMatchers(HttpMethod.GET, "/api/paperLogs")
                        .hasAnyAuthority("ROLE_ADMIN", "ROLE_SUPER_ADMIN")
                        .requestMatchers(HttpMethod.HEAD, "/api/paperLogs")
                        .hasAnyAuthority("ROLE_ADMIN", "ROLE_SUPER_ADMIN")

                        .anyRequest().denyAll())
                .formLogin(AbstractAuthenticationFilterConfigurer::permitAll)
                .rememberMe((remember) -> remember
                        .rememberMeServices(rememberMeServices(userDetailsService()))
                )
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutRequestMatcher(new AntPathRequestMatcher("/logout", HttpMethod.POST.name()))
                        .logoutSuccessUrl("/")
                        .permitAll())
                .build();
    }


    @Bean
    RememberMeServices rememberMeServices(UserDetailsService userDetailsService) {
        return new TokenBasedRememberMeServices(
                rememberMeKey,
                userDetailsService,
                TokenBasedRememberMeServices.RememberMeTokenAlgorithm.SHA256
        );
    }


    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService());
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
