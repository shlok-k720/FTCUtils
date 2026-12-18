// SIMULATOR STUB — not the FTC SDK. Just enough of the SDK surface for
// the dashboard sources to compile and run on a desktop JVM. Never
// shipped: tools/ is not a Gradle module and no artifact includes it.
package org.firstinspires.ftc.robotcore.external;

public interface Telemetry {

    enum DisplayFormat { CLASSIC, MONOSPACE, HTML }

    interface Item {
        Item setCaption(String caption);
        Item setValue(Object value);
        Item setValue(String format, Object... args);
        Item setRetained(Boolean retained);
        boolean isRetained();
        String getCaption();
    }

    interface Line {
        Item addData(String caption, Object value);
        Item addData(String caption, String format, Object... args);
        Item addData(String caption, Func<?> valueProducer);
        Item addData(String caption, String format, Func<?> valueProducer);
    }

    interface Log {
        void add(String entry);
        void add(String format, Object... args);
        void clear();
        int getCapacity();
        void setCapacity(int capacity);
        DisplayFormat getDisplayOrder();
        void setDisplayOrder(DisplayFormat displayOrder);
    }

    Item addData(String caption, Object value);
    Item addData(String caption, String format, Object... args);
    Item addData(String caption, Func<?> valueProducer);
    Item addData(String caption, String format, Func<?> valueProducer);
    boolean removeItem(Item item);
    void clear();
    void clearAll();
    Object addAction(Runnable action);
    boolean removeAction(Object token);
    Line addLine();
    Line addLine(String lineCaption);
    boolean removeLine(Line line);
    boolean update();
    String getCaptionValueSeparator();
    void setCaptionValueSeparator(String captionValueSeparator);
    String getItemSeparator();
    void setItemSeparator(String itemSeparator);
    boolean isAutoClear();
    void setAutoClear(boolean autoClear);
    int getMsTransmissionInterval();
    void setMsTransmissionInterval(int msTransmissionInterval);
    Log log();
    DisplayFormat getDisplayFormat();
    void setDisplayFormat(DisplayFormat displayFormat);
}
