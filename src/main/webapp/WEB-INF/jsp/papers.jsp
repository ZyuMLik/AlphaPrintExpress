<%@ taglib prefix="c" uri="http://java.sun.com/jstl/core_rt" %>
<%@ taglib prefix="form" uri="http://www.springframework.org/tags/form" %>
<%@ taglib prefix="sec" uri="http://www.springframework.org/security/tags" %>


<%@ page contentType="text/html;charset=UTF-8" language="java" %>



<html>
<head>
    <title>Бумага АльфаПринт Экспресс</title>

    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/css/bootstrap.min.css" rel="stylesheet" integrity="sha384-QWTKZyjpPEjISv5WaRU9OFeRpok6YctnYmDr5pNlyT2bRjXh0JMhjY6hW+ALEwIH" crossorigin="anonymous">
    <script src="https://cdn.jsdelivr.net/npm/bootstrap@5.3.3/dist/js/bootstrap.bundle.min.js" integrity="sha384-YvpcrYf0tY3lHB60NNkmXc5s9fDVZLESaAA55NDzOxhy9GkcIdslK1eN7N6jIeHz" crossorigin="anonymous"></script>

</head>


<body>


<header class="p-3 mb-3 border-bottom">
    <div class="container">
        <div class="d-flex flex-wrap align-items-center justify-content-center justify-content-lg-start">
            <a href="/" class="d-flex align-items-center mb-2 mb-lg-0 link-body-emphasis text-decoration-none">
                <svg xmlns="http://www.w3.org/2000/svg" width="30" height="30" fill="currentColor" class="bi bi-printer-fill" viewBox="0 0 16 16">
                    <path d="M5 1a2 2 0 0 0-2 2v1h10V3a2 2 0 0 0-2-2zm6 8H5a1 1 0 0 0-1 1v3a1 1 0 0 0 1 1h6a1 1 0 0 0 1-1v-3a1 1 0 0 0-1-1"/>
                    <path d="M0 7a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-1v-2a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v2H2a2 2 0 0 1-2-2zm2.5 1a.5.5 0 1 0 0-1 .5.5 0 0 0 0 1"/>
                </svg><use xlink:href="/"></use></svg>
            </a>

            <ul class="nav col-12 col-lg-auto me-lg-auto mb-2 justify-content-center mb-md-0">
                <li><a href="/papers" class="nav-link px-2 link-secondary">Бумага</a></li>
<%--                <li><a href="#" class="nav-link px-2 link-body-emphasis">Inventory</a></li>--%>
<%--                <li><a href="#" class="nav-link px-2 link-body-emphasis">Customers</a></li>--%>
<%--                <li><a href="#" class="nav-link px-2 link-body-emphasis">Products</a></li>--%>
            </ul>
            <sec:authorize access="isAuthenticated()" var="nnn">
            <div class="me-2">
                ${nameLogin}
            </div>
            </sec:authorize>

            <sec:authorize access="isAnonymous()">
                <div class="dropdown text-end">
                    <a class="nav-link dropdown-toggle" href="#" role="button" data-bs-toggle="dropdown" aria-expanded="false">
                        Вход
                    </a>
                    <ul class="dropdown-menu">
                        <li><a class="dropdown-item" href="/login">Войти</a></li>
                        <li><a class="dropdown-item" href="/addUser">Регистрация</a></li>
    <%--                    <li><a class="dropdown-item" href="#">Something else here</a></li>--%>
                    </ul>
                </div>
            </sec:authorize>
        </div>
    </div>
</header>





<br><br><br>
<h2 class="text-center text-primary">Бумага АльфаПринт Экспресс</h2>
<br><br><br>



<div class="container">

<%--    <label for="papersList" class="form-label">Поиск бумаги</label>--%>

        <form:form action="searchPapers" modelAttribute="nameSearch" class="row g-2 align-items-center">
            <div class="col-5">
                <form:input path="name"  class="form-control" placeholder="Введите наименование для поиска бумаги..." />
            </div>
            <div class="col-auto">
                <input type="submit" value="Искать" >
             </div>
            <sec:authorize access="hasRole('ROLE_ADMIN')">
                <div class="col-auto">
                    <input type="button" value="Добавить" onclick="window.location.href = 'addNewPaper'" />
                </div>
            </sec:authorize>
        </form:form>




    <table class="table table-striped table-hover text-center mx-auto p-3 m-3">
<%--        table-sm--%>
        <tr>
            <th>Ячейка</th>
            <th>Наименование</th>
            <th>Плотность</th>
            <th>Формат</th>
            <th>Остаток</th>
            <th></th>
        </tr>


        <c:forEach var="paper" items="${allPapers}">
            <c:url var="updateButton" value="updatePaper">
                <c:param name="paperID" value="${paper.id}"/>
            </c:url>
            <tr>
                <td>${paper.cell}</td>
                <td align="left">${paper.name}</td>
                <td>${paper.density} г/м2</td>
                <td>${paper.width}х${paper.height}мм</td>
                <c:if test="${paper.sheets >= 20}">
                    <td>${paper.sheets}</td>
                </c:if>
                <c:if test="${paper.sheets < 0}">
                    <td  bgcolor= "#f5f5dc">--</td>
                </c:if>
                <c:if test="${paper.sheets < 20 && paper.sheets >= 0 }">
                    <td class="text-bg-info">${paper.sheets}</td>
                </c:if>
                <td>
                    <sec:authorize access="hasRole('ROLE_ADMIN')">
                        <input type="button" value="Изменить" onclick="window.location.href = '${updateButton}'">
                    </sec:authorize>
                </td>
            </tr>
        </c:forEach>




    </table>
    <sec:authorize access="hasRole('ROLE_ADMIN')">
        <input type="button" value="Добавить" onclick="window.location.href = 'addNewPaper'"/>
    </sec:authorize>
</div>
<br>
<%--<input type="button" value="Добавить" onclick="window.location.href = 'addNewPaper'"/>--%>
</body>
</html>
