package dev.bothub.model.persistence;

import dev.bothub.model.domain.ModelDetails;
import dev.bothub.model.domain.ModelSettings;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.net.URI;

@Entity
@Table(name = "models")
public class Model {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, columnDefinition = "text")
    private String name;

    @Column(columnDefinition = "text")
    private String providerName;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false, columnDefinition = "text")
    private String apiBaseUrl;

    @Column(nullable = false, columnDefinition = "text")
    private String apiToken;

    @Column(nullable = false)
    private int requestCostBotties;

    protected Model() {}

    public Model(ModelSettings settings) {
        update(settings);
    }

    public long getId() {
        return id;
    }

    public ModelSettings settings() {
        return new ModelSettings(
                new ModelSettings.Connection(URI.create(apiBaseUrl), apiToken, name),
                requestCostBotties,
                providerName,
                description);
    }

    public void update(ModelSettings settings) {
        var connection = settings.connection();
        name = connection.name();
        providerName = settings.providerName();
        description = settings.description();
        apiBaseUrl = connection.apiBaseUrl().toString();
        apiToken = connection.apiToken();
        requestCostBotties = settings.requestCostBotties();
    }

    public ModelDetails details() {
        return ModelDetails.from(getId(), settings());
    }
}
