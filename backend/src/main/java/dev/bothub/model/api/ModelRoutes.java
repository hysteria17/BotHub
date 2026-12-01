package dev.bothub.model.api;

public final class ModelRoutes {
    public static final String COLLECTION = "/api/v1/models";
    public static final String TEST = COLLECTION + "/test-connection";
    public static final String DETAIL = COLLECTION + "/{modelId}";

    private ModelRoutes() {}
}
