package com.example.jetbrainsplugin.parser

import com.github.gumtreediff.tree.Tree

// Top-level conversion: given a GumTree Tree (assumed to be a CompilationUnit),
// return a list of Java code lines.
fun convertTreeToJavaLines(root: Tree): List<String> {
    val lines = mutableListOf<String>()

    // Process package declaration (if any)
    root.getChildren().filter { it.getType().toString() == "PackageDeclaration" }.forEach { pkg ->
        // Assume package name is a dot-joined series of SimpleName nodes.
        val pkgName = pkg.getChildren()
            .filter { it.getType().toString() == "SimpleName" }
            .joinToString(".") { it.getLabel() }
        lines.add("package $pkgName;")
        lines.add("")
    }

    // Process import declarations
    root.getChildren().filter { it.getType().toString() == "ImportDeclaration" }.forEach { imp ->
        // Assume import is defined by a QualifiedName child.
        val importName = imp.getChildren()
            .filter { it.getType().toString() == "QualifiedName" }
            .joinToString(".") { it.getLabel() }
        lines.add("import $importName;")
    }
    if (lines.isNotEmpty()) lines.add("")

    // Process top-level type declarations (e.g. classes, interfaces)
    root.getChildren().filter { it.getType().toString() == "TypeDeclaration" }
        .forEach { type -> lines.addAll(processTypeDeclaration(type)) }

    return lines
}

// Process a type declaration (for example, a class).
fun processTypeDeclaration(typeNode: Tree): List<String> {
    val lines = mutableListOf<String>()

    // Optionally, process Javadoc (omitted here for brevity)

    // Gather modifiers (e.g. public), the type kind (e.g. class) and the type name.
    val modifiers = typeNode.getChildren()
        .filter { it.getType().toString() == "Modifier" }
        .joinToString(" ") { it.getLabel() }
    val kind = typeNode.getChildren()
        .find { it.getType().toString() == "TYPE_DECLARATION_KIND" }
        ?.getLabel() ?: "class"
    val typeName = typeNode.getChildren()
        .find { it.getType().toString() == "SimpleName" }
        ?.getLabel() ?: "Unknown"
    lines.add("$modifiers $kind $typeName {".trim())

    // Process members inside the type: fields and methods.
    for (child in typeNode.getChildren()) {
        when (child.getType().toString()) {
            "FieldDeclaration" -> {
                val fieldLine = processFieldDeclaration(child)
                lines.add("    $fieldLine")
            }
            "MethodDeclaration" -> {
                val methodLines = processMethodDeclaration(child)
                methodLines.forEach { lines.add("    $it") }
                lines.add("") // blank line between methods
            }
            // You could add nested type declarations, static initializers, etc.
        }
    }

    lines.add("}")
    return lines
}

// Process a field declaration.
fun processFieldDeclaration(fieldNode: Tree): String {
    // Get modifiers
    val modifiers = fieldNode.getChildren()
        .filter { it.getType().toString() == "Modifier" }
        .joinToString(" ") { it.getLabel() }
    // Get the type node (e.g. SimpleType or ParameterizedType or PrimitiveType)
    val typeNode = fieldNode.getChildren().find { it.getType().toString().endsWith("Type") }
    val typeStr = processTypeNode(typeNode)
    // Get the variable declaration fragment.
    val varFrag = fieldNode.getChildren().find { it.getType().toString() == "VariableDeclarationFragment" }
    val varName = varFrag?.getChildren()?.find { it.getType().toString() == "SimpleName" }?.getLabel() ?: "unknown"
    // Look for an initializer (could be an InfixExpression, ClassInstanceCreation, Literal, etc.)
    val initializerNode = varFrag?.getChildren()?.find { child ->
        val t = child.getType().toString()
        t.endsWith("Expression") || t == "ClassInstanceCreation" || t.endsWith("Literal") || t == "NumberLiteral"
    }
    val initializerStr = initializerNode?.let { processExpression(it) }?.let { " = $it" } ?: ""
    return "$modifiers $typeStr $varName$initializerStr;"
}

// Process a type node (handles simple, parameterized, and primitive types).
fun processTypeNode(typeNode: Tree?): String {
    if (typeNode == null) return "Object"
    return when (typeNode.getType().toString()) {
        "SimpleType" -> {
            typeNode.getChildren().find { it.getType().toString() == "SimpleName" }?.getLabel() ?: "Object"
        }
        "ParameterizedType" -> {
            val rawType = typeNode.getChildren()
                .find { it.getType().toString() == "SimpleType" }
                ?.let { processTypeNode(it) } ?: "Object"
            // In many cases, additional type parameters follow.
            val typeArgs = typeNode.getChildren().filter { it.getType().toString() == "SimpleType" }.drop(1)
                .map { processTypeNode(it) }
            if (typeArgs.isNotEmpty()) "$rawType<${typeArgs.joinToString(", ")}>" else rawType
        }
        "PrimitiveType" -> typeNode.getLabel() ?: "int"
        else -> typeNode.getLabel() ?: "Object"
    }
}

// Process an expression node (handles string literals, numbers, infix expressions, and object creation).
fun processExpression(exprNode: Tree): String {
    return when (exprNode.getType().toString()) {
        "StringLiteral" -> exprNode.getLabel() ?: "\"\""
        "NumberLiteral" -> exprNode.getLabel() ?: "0"
        "InfixExpression" -> {
            // For example, string concatenation; process each child and join with the operator.
            // In the AST the operator may be a separate child.
            val parts = exprNode.getChildren().map { processExpression(it) }
            parts.joinToString(" + ")
        }
        "ClassInstanceCreation" -> {
            val typeStr = exprNode.getChildren()
                .find { it.getType().toString().endsWith("Type") }
                ?.let { processTypeNode(it) } ?: "Object"
            "new $typeStr()"
        }
        else -> {
            // Fallback: if a leaf then return its label, else join children.
            if (exprNode.isLeaf()) exprNode.getLabel() ?: ""
            else exprNode.getChildren().joinToString(" ") { processExpression(it) }
        }
    }
}

// Process a method declaration.
fun processMethodDeclaration(methodNode: Tree): List<String> {
    val lines = mutableListOf<String>()
    val modifiers = methodNode.getChildren()
        .filter { it.getType().toString() == "Modifier" }
        .joinToString(" ") { it.getLabel() }
    // For constructors there is no return type.
    val returnTypeNode = methodNode.getChildren().find {
        val t = it.getType().toString()
        t == "SimpleType" || t == "PrimitiveType"
    }
    val returnTypeStr = returnTypeNode?.let { processTypeNode(it) } ?: ""
    val methodName = methodNode.getChildren()
        .find { it.getType().toString() == "SimpleName" }
        ?.getLabel() ?: "unknown"
    // Process parameters: SingleVariableDeclaration nodes.
    val params = methodNode.getChildren().filter { it.getType().toString() == "SingleVariableDeclaration" }
        .map { param ->
            val paramType = param.getChildren()
                .find { it.getType().toString().endsWith("Type") }
                ?.let { processTypeNode(it) } ?: "Object"
            val paramName = param.getChildren().find { it.getType().toString() == "SimpleName" }?.getLabel() ?: "arg"
            "$paramType $paramName"
        }
    val paramStr = params.joinToString(", ")
    val signature = if (returnTypeStr.isEmpty()) {
        "$modifiers $methodName($paramStr) {".trim()
    } else {
        "$modifiers $returnTypeStr $methodName($paramStr) {".trim()
    }
    lines.add(signature)

    // Process the method body (Block node)
    val bodyNode = methodNode.getChildren().find { it.getType().toString() == "Block" }
    if (bodyNode != null) {
        lines.addAll(processBlock(bodyNode, indent = "    "))
    }
    lines.add("}")
    return lines
}

// Process a block (list of statements), with a given indentation.
fun processBlock(blockNode: Tree, indent: String = ""): List<String> {
    val lines = mutableListOf<String>()
    for (child in blockNode.getChildren()) {
        when (child.getType().toString()) {
            "VariableDeclarationStatement" -> {
                // In block, variable declarations look like field declarations.
                lines.add(indent + processVariableDeclaration(child))
            }
            "ExpressionStatement" -> {
                val expr = child.getChildren().firstOrNull()
                val exprStr = expr?.let { processExpression(it) } ?: "// unknown expression"
                lines.add(indent + exprStr + ";")
            }
            "ReturnStatement" -> {
                val expr = child.getChildren().firstOrNull()
                val exprStr = expr?.let { processExpression(it) } ?: ""
                lines.add(indent + "return $exprStr;")
            }
            "TryStatement" -> {
                lines.addAll(processTryStatement(child, indent))
            }
            "IfStatement" -> {
                lines.addAll(processIfStatement(child, indent))
            }
            "ForStatement" -> {
                lines.addAll(processForStatement(child, indent))
            }
            else -> {
                lines.add(indent + "// TODO: " + child.getType().toString())
            }
        }
    }
    return lines
}

// Process a variable declaration (used in blocks, e.g. for loop initializers).
fun processVariableDeclaration(varDecl: Tree): String {
    // Similar to a field declaration but usually without modifiers.
    val typeNode = varDecl.getChildren().find { it.getType().toString().endsWith("Type") }
    val typeStr = processTypeNode(typeNode)
    val varFrag = varDecl.getChildren().find { it.getType().toString() == "VariableDeclarationFragment" }
    val varName = varFrag?.getChildren()?.find { it.getType().toString() == "SimpleName" }?.getLabel() ?: "unknown"
    val initializerNode = varFrag?.getChildren()?.find { child ->
        val t = child.getType().toString()
        t.endsWith("Expression") || t == "ClassInstanceCreation" || t.endsWith("Literal") || t == "NumberLiteral"
    }
    val initializerStr = initializerNode?.let { processExpression(it) }?.let { " = $it" } ?: ""
    // In for-loop declarations you may not want a trailing semicolon.
    return "$typeStr $varName$initializerStr;"
}

// Process a try statement.
fun processTryStatement(tryNode: Tree, indent: String): List<String> {
    val lines = mutableListOf<String>()
    val tryBlock = tryNode.getChildren().find { it.getType().toString() == "Block" }
    lines.add(indent + "try {")
    if (tryBlock != null) {
        lines.addAll(processBlock(tryBlock, indent + "    "))
    }
    lines.add(indent + "}")
    // Process catch clauses
    for (child in tryNode.getChildren()) {
        if (child.getType().toString() == "CatchClause") {
            lines.addAll(processCatchClause(child, indent))
        }
    }
    // Optionally, handle finally clause if present.
    return lines
}

// Process a catch clause.
fun processCatchClause(catchNode: Tree, indent: String): List<String> {
    val lines = mutableListOf<String>()
    val paramNode = catchNode.getChildren().find { it.getType().toString() == "SingleVariableDeclaration" }
    val exceptionType = paramNode?.getChildren()
        ?.find { it.getType().toString().endsWith("Type") }
        ?.let { processTypeNode(it) } ?: "Exception"
    val exceptionName = paramNode?.getChildren()
        ?.find { it.getType().toString() == "SimpleName" }
        ?.getLabel() ?: "e"
    lines.add(indent + "catch ($exceptionType $exceptionName) {")
    val blockNode = catchNode.getChildren().find { it.getType().toString() == "Block" }
    if (blockNode != null) {
        lines.addAll(processBlock(blockNode, indent + "    "))
    }
    lines.add(indent + "}")
    return lines
}

// Process an if statement.
fun processIfStatement(ifNode: Tree, indent: String): List<String> {
    val lines = mutableListOf<String>()
    // Typically, the condition is stored in a child (often an InfixExpression or MethodInvocation).
    val conditionNode = ifNode.getChildren().find {
        val t = it.getType().toString()
        t == "InfixExpression" || t == "MethodInvocation"
    }
    val conditionStr = conditionNode?.let { processExpression(it) } ?: "/* condition */"
    lines.add(indent + "if ($conditionStr) {")
    val ifBlock = ifNode.getChildren().find { it.getType().toString() == "Block" }
    if (ifBlock != null) {
        lines.addAll(processBlock(ifBlock, indent + "    "))
    }
    lines.add(indent + "}")
    // Check for an else block (if present)
    val elseNode = ifNode.getChildren().find {
        val t = it.getType().toString()
        t == "ElseStatement" || t == "Block"
    }
    if (elseNode != null) {
        lines.add(indent + "else {")
        lines.addAll(processBlock(elseNode, indent + "    "))
        lines.add(indent + "}")
    }
    return lines
}

// Process a for statement.
fun processForStatement(forNode: Tree, indent: String): List<String> {
    val lines = mutableListOf<String>()
    // ForStatement typically contains:
    // - a VariableDeclarationExpression for initialization
    // - an InfixExpression for the loop condition
    // - a PostfixExpression for the update
    // - a Block for the loop body.
    val initNode = forNode.getChildren().find { it.getType().toString() == "VariableDeclarationExpression" }
    val initStr = initNode?.let { processVariableDeclaration(it) } ?: ""
    val conditionNode = forNode.getChildren().find { it.getType().toString() == "InfixExpression" }
    val conditionStr = conditionNode?.let { processExpression(it) } ?: ""
    val updateNode = forNode.getChildren().find { it.getType().toString() == "PostfixExpression" }
    val updateStr = updateNode?.let { processExpression(it) } ?: ""
    // Construct the for-header.
    // (In a full implementation you might need to handle multiple initializations or update expressions.)
    val forHeader = "for ($initStr $conditionStr; $updateStr)"
    lines.add(indent + forHeader + " {")
    val bodyNode = forNode.getChildren().find { it.getType().toString() == "Block" }
    if (bodyNode != null) {
        lines.addAll(processBlock(bodyNode, indent + "    "))
    }
    lines.add(indent + "}")
    return lines
}
