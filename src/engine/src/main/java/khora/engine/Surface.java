package khora.engine;

/** Something on the bus that receives events. */
public interface Surface {

    void receive(LoggedEvent e, Delivery d);
}
