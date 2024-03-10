<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ taglib prefix="c" uri="http://java.sun.com/jstl/core_rt" %>
<%@ taglib prefix="fn" uri="http://java.sun.com/jsp/jstl/functions" %>

<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<html>
<head>
    <title>Редактирование бумаги</title>


    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/css/bootstrap.min.css" rel="stylesheet" integrity="sha384-QWTKZyjpPEjISv5WaRU9OFeRpok6YctnYmDr5pNlyT2bRjXh0JMhjY6hW+ALEwIH" crossorigin="anonymous">
    <script src="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/js/bootstrap.bundle.min.js" integrity="sha384-YvpcrYf0tY3lHB60NNkmXc5s9fDVZLESaAA55NDzOxhy9GkcIdslK1eN7N6jIeHz" crossorigin="anonymous"></script>


</head>
<body>



<br>
<div class="container " >

        <h2>Редактирование бумаги</h2>



    <form:form action="savePaper" modelAttribute="paper" class="row g-1 align-items-centert">

        <form:hidden path="id"/><br>
        <div class="form-floating col-auto">
            <form:input path="cell" class="form-control" id="floatingCell" />
            <form:errors path="cell" cssStyle="color: orangered"/>
            <label for="floatingCell">Введите номер ячейки</label>
        </div>
        <div class="w-100"></div>

        <div class="form-floating col-5">
            <form:input path="name" class="form-control" id="floatingName" />
            <label for="floatingCell">Наименование бумаги</label>
            <form:errors path="name" cssStyle="color: orangered"/>
        </div>
        <div class="w-100"></div>

        <div class="form-floating col-5">
            <form:input path="density" class="form-control" id="floatingDensity"/>
            <label for="floatingDensity">Плотность бумаги</label>
        </div>

        <div class="w-100"></div>

        <div class="row g-1 align-items-center" id="floatingSize">
            <label for="floatingSize" class="form-text">Размер листа в мм</label>
            <div class="col-1" id="floatingSizeW"><form:input path="width" class="form-control"/></div>
<%--            <div><span class="form-text">x</span></div>--%>
            <div class="col-1"><form:input path="height" class="form-control"/></div>
<%--            <div><span class="form-text">мм</span></div>--%>


        </div>





        <div class="w-100"></div>
        <div class="form-floating col-2">
            <form:input path="sheets" class="form-control" id="floatingdSheets"/>
            <label for="floatingDensity">Количество листов</label>
        </div>
        <div class="w-100"></div>

        <input type="submit" value="Сохранить" class="btn btn-primary col-2" > <br><br>

        <c:url var="deleteButton" value="/deletePaper">
            <c:param name="paperID" value="${paper.id}"/>
        </c:url>
    <%--    <input type="submit" value="Удалить" onclick="confirmRemoval()">--%>
    </form:form>
    <div class="w-100"></div>
    <div class="w-100"></div>
    <div class="w-100"></div>
    <button type="button" class="btn btn-outline-danger" onclick="confirmRemoval()">Удалить</button>
    <script>
        function confirmRemoval() {
            if (confirm("Вы уверены, что хотите удалить ${paper.name} из базы?")) {
                window.location.href = '${deleteButton}'
                return true;
            } else {
                return false;
            }
        }
    </script>
</div>
</body>
</html>
