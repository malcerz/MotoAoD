package pl.motoaod;
interface IBrightnessControl {
    String renew(float brightness) = 0;
    String clear() = 1;
    void destroy() = 16777114;
}
