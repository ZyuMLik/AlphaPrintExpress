<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ taglib prefix="c" uri="http://java.sun.com/jstl/core" %>
<%--
  Created by IntelliJ IDEA.
  User: zyuml
  Date: 03.03.2024
  Time: 12:54
  To change this template use File | Settings | File Templates.
--%>
<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<html>
<head>
    <title>Регистрация сотрудника</title>

    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/css/bootstrap.min.css" rel="stylesheet" integrity="sha384-QWTKZyjpPEjISv5WaRU9OFeRpok6YctnYmDr5pNlyT2bRjXh0JMhjY6hW+ALEwIH" crossorigin="anonymous">
    <script src="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/js/bootstrap.bundle.min.js" integrity="sha384-YvpcrYf0tY3lHB60NNkmXc5s9fDVZLESaAA55NDzOxhy9GkcIdslK1eN7N6jIeHz" crossorigin="anonymous"></script>

</head>
<body>




    <div class="container" >
        <h2>Регистрация</h2>


        <form:form action="saveUser" modelAttribute="user" class="row g-1 align-items-centert">

            <form:hidden path="id"/><br>

            <div class="form-floating col-auto">
                <form:input path="name" class="form-control" id="floatingName" placeholder="Логин" />
                <form:errors path="name" cssStyle="color: orangered"/>
                <label for="floatingName">Логин</label>
            </div>

            <div class="w-100"></div>

            <div class="form-floating col-auto">
                <form:input path="password" type="password" class="form-control" id="floatingPass" placeholder="Пароль" />
                <label for="floatingPass">Пароль</label>
                <form:errors path="password" cssStyle="color: orangered"/>
            </div>

            <div class="w-100"></div>



            <input type="submit" value="Сохранить" class="btn btn-primary col-auto" > <br><br>

        </form:form>
    </div>


</body>
</html>
