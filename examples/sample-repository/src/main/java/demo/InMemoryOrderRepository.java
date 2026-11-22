package demo;

public class InMemoryOrderRepository implements OrderRepository {
    @Override
    public String findById(long id) {
        return "Order " + id;
    }
}
