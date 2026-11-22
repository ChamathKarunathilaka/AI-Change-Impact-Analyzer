package demo;

public class OrderService {
    private final OrderRepository repository;

    public OrderService(OrderRepository repository) {
        this.repository = repository;
    }

    public String findOrder(long id) {
        return repository.findById(id);
    }
}
