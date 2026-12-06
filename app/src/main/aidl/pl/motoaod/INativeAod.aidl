package pl.motoaod;
interface INativeAod {
    String readSettings() = 0;
    String writeSettings(String enabled, String alwaysOn) = 1;
    String displayDiagnostics() = 2;
    void destroy() = 16777114;
}
