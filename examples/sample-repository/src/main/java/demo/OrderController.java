package demo;

public class OrderController {
    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    public String getOrder(long id) {
        return service.findOrder(id);
    }
}
