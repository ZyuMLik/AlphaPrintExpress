package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import java.util.List;

public interface PricesService<T> {
    List<T> getAllPrice();
    void savePrice(T t);
    T getPrice(int id);
    void deletePrice(int id);
}
