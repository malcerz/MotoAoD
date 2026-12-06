package pl.motoaod;
interface INativeAod {
    String readSettings();
    String writeSettings(String enabled, String alwaysOn);
    String displayDiagnostics();
    void destroy() = 16777114;
}
