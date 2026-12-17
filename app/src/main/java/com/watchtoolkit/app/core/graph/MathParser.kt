package com.watchtoolkit.app.core.graph

class MathParseException(message: String) : IllegalArgumentException(message)

/**
 * Custom offline recursive-descent parser compiled to a fast MathNode tree.
 * Enforces expression length, depth, node-count limits, and exact operator precedence.
 */
object MathParser {
    const val MAX_EXPRESSION_LENGTH = 160
    const val MAX_AST_DEPTH = 32
    const val MAX_AST_NODES = 128

    private enum class TokenKind {
        NUMBER,
        IDENT,
        PLUS,
        MINUS,
        STAR,
        SLASH,
        CARET,
        BANG,
        LPAREN,
        RPAREN,
        COMMA,
        EOF
    }

    private data class Token(
        val kind: TokenKind,
        val text: String,
        val number: Double = 0.0
    )

    fun normalizeInput(raw: String): String = raw
        .replace("π", "pi")
        .replace("θ", "theta")
        .replace('×', '*')
        .replace('÷', '/')
        .replace('−', '-')
        .trim()

    fun parse(rawInput: String, isPolarMode: Boolean = false): MathNode {
        val input = normalizeInput(rawInput)
        if (input.isEmpty()) throw MathParseException("Empty expression")
        if (input.length > MAX_EXPRESSION_LENGTH) {
            throw MathParseException("Expression exceeds $MAX_EXPRESSION_LENGTH characters")
        }
        val tokens = tokenize(input)
        val parser = ParserCursor(tokens, isPolarMode)
        val node = parser.parseExpression(depth = 0)
        if (parser.peek().kind != TokenKind.EOF) {
            throw MathParseException("Unexpected token '${parser.peek().text}'")
        }
        return node
    }

    fun tryParse(rawInput: String, isPolarMode: Boolean = false): Result<MathNode> =
        runCatching { parse(rawInput, isPolarMode) }

    private fun tokenize(input: String): List<Token> {
        val tokens = ArrayList<Token>(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || ch == '.' -> {
                    val start = i
                    var dots = 0
                    while (i < input.length && (input[i].isDigit() || input[i] == '.')) {
                        if (input[i] == '.') {
                            dots++
                            if (dots > 1) throw MathParseException("Invalid number near '$ch'")
                        }
                        i++
                    }
                    val str = input.substring(start, i)
                    if (str == ".") throw MathParseException("Invalid standalone '.'")
                    val num = str.toDoubleOrNull()
                        ?: throw MathParseException("Invalid number '$str'")
                    tokens.add(Token(TokenKind.NUMBER, str, num))
                }
                ch.isLetter() -> {
                    val start = i
                    while (i < input.length && input[i].isLetter()) {
                        i++
                    }
                    val word = input.substring(start, i)
                    tokens.add(Token(TokenKind.IDENT, word))
                }
                ch == '+' -> {
                    tokens.add(Token(TokenKind.PLUS, "+"))
                    i++
                }
                ch == '-' -> {
                    tokens.add(Token(TokenKind.MINUS, "-"))
                    i++
                }
                ch == '*' -> {
                    tokens.add(Token(TokenKind.STAR, "*"))
                    i++
                }
                ch == '/' -> {
                    tokens.add(Token(TokenKind.SLASH, "/"))
                    i++
                }
                ch == '^' -> {
                    tokens.add(Token(TokenKind.CARET, "^"))
                    i++
                }
                ch == '!' -> {
                    tokens.add(Token(TokenKind.BANG, "!"))
                    i++
                }
                ch == '(' -> {
                    tokens.add(Token(TokenKind.LPAREN, "("))
                    i++
                }
                ch == ')' -> {
                    tokens.add(Token(TokenKind.RPAREN, ")"))
                    i++
                }
                ch == ',' -> {
                    tokens.add(Token(TokenKind.COMMA, ","))
                    i++
                }
                else -> throw MathParseException("Unsupported character '$ch'")
            }
        }
        tokens.add(Token(TokenKind.EOF, ""))
        return tokens
    }

    private class ParserCursor(
        private val tokens: List<Token>,
        private val isPolarMode: Boolean
    ) {
        private var pos = 0
        private var nodeCount = 0

        fun peek(): Token = tokens[pos]

        private fun consume(): Token = tokens[pos++]

        private fun trackNode(depth: Int) {
            if (depth > MAX_AST_DEPTH) {
                throw MathParseException("Expression nesting exceeds $MAX_AST_DEPTH levels")
            }
            nodeCount++
            if (nodeCount > MAX_AST_NODES) {
                throw MathParseException("Expression exceeds $MAX_AST_NODES operations")
            }
        }

        fun parseExpression(depth: Int): MathNode = parseAddSub(depth + 1)

        private fun parseAddSub(depth: Int): MathNode {
            var left = parseMulDiv(depth)
            while (peek().kind == TokenKind.PLUS || peek().kind == TokenKind.MINUS) {
                val op = consume().kind
                val right = parseMulDiv(depth)
                trackNode(depth)
                left = MathNode.BinaryNode(
                    op = if (op == TokenKind.PLUS) BinaryOp.ADD else BinaryOp.SUB,
                    left = left,
                    right = right
                )
            }
            return left
        }

        private fun parseMulDiv(depth: Int): MathNode {
            var left = parseUnary(depth)
            while (true) {
                val next = peek().kind
                when {
                    next == TokenKind.STAR -> {
                        consume()
                        val right = parseUnary(depth)
                        trackNode(depth)
                        left = MathNode.BinaryNode(BinaryOp.MUL, left, right)
                    }
                    next == TokenKind.SLASH -> {
                        consume()
                        val right = parseUnary(depth)
                        trackNode(depth)
                        left = MathNode.BinaryNode(BinaryOp.DIV, left, right)
                    }
                    startsImplicitFactor(next) -> {
                        val right = parseUnary(depth)
                        trackNode(depth)
                        left = MathNode.BinaryNode(BinaryOp.MUL, left, right)
                    }
                    else -> break
                }
            }
            return left
        }

        private fun startsImplicitFactor(kind: TokenKind): Boolean =
            kind == TokenKind.NUMBER || kind == TokenKind.IDENT || kind == TokenKind.LPAREN

        /**
         * Unary sign has lower precedence than '^' and '!', so -x^2 = -(x^2).
         */
        private fun parseUnary(depth: Int): MathNode {
            return when (peek().kind) {
                TokenKind.PLUS -> {
                    consume()
                    parseUnary(depth + 1)
                }
                TokenKind.MINUS -> {
                    consume()
                    val child = parseUnary(depth + 1)
                    trackNode(depth)
                    MathNode.UnaryNode(negate = true, child = child)
                }
                else -> parsePower(depth)
            }
        }

        /**
         * Right-associative exponentiation: 2^3^2 = 2^(3^2) and 2^-3 = 2^(-3).
         */
        private fun parsePower(depth: Int): MathNode {
            val base = parsePostfix(depth)
            if (peek().kind == TokenKind.CARET) {
                consume()
                val exponent = parseUnary(depth + 1)
                trackNode(depth)
                return MathNode.BinaryNode(BinaryOp.POW, base, exponent)
            }
            return base
        }

        private fun parsePostfix(depth: Int): MathNode {
            var expr = parsePrimary(depth)
            while (peek().kind == TokenKind.BANG) {
                consume()
                trackNode(depth)
                expr = MathNode.PostfixFactorialNode(expr)
            }
            return expr
        }

        private fun parsePrimary(depth: Int): MathNode {
            val tok = peek()
            return when (tok.kind) {
                TokenKind.NUMBER -> {
                    consume()
                    trackNode(depth)
                    MathNode.NumberNode(tok.number)
                }
                TokenKind.LPAREN -> {
                    consume()
                    val inner = parseExpression(depth + 1)
                    if (peek().kind != TokenKind.RPAREN) {
                        throw MathParseException("Missing closing ')'")
                    }
                    consume()
                    inner
                }
                TokenKind.IDENT -> {
                    consume()
                    resolveIdentifier(tok.text, depth)
                }
                else -> throw MathParseException("Unexpected '${tok.text}'")
            }
        }

        private fun resolveIdentifier(name: String, depth: Int): MathNode {
            val lower = name.lowercase()

            // Multi-letter function call when followed by '('
            val fn = MathFunc.fromName(lower)
            if (fn != null) {
                if (peek().kind != TokenKind.LPAREN) {
                    throw MathParseException("Function '$name' requires parentheses")
                }
                consume() // '('
                val args = ArrayList<MathNode>(2)
                if (peek().kind != TokenKind.RPAREN) {
                    args.add(parseExpression(depth + 1))
                    while (peek().kind == TokenKind.COMMA) {
                        consume()
                        args.add(parseExpression(depth + 1))
                    }
                }
                if (peek().kind != TokenKind.RPAREN) {
                    throw MathParseException("Missing ')' after $name")
                }
                consume()
                if (args.size !in fn.arityMin..fn.arityMax) {
                    throw MathParseException("$name expects ${fn.arityMin}..${fn.arityMax} args")
                }
                trackNode(depth)
                return MathNode.CallNode(fn, args)
            }

            // Built-in constants & coordinates
            return when (lower) {
                "pi" -> {
                    trackNode(depth)
                    MathNode.ConstantNode(BuiltinConst.PI_CONST)
                }
                "e" -> {
                    trackNode(depth)
                    MathNode.ConstantNode(BuiltinConst.E_CONST)
                }
                "x" -> {
                    trackNode(depth)
                    MathNode.VariableNode(BuiltinVar.X)
                }
                "y" -> {
                    trackNode(depth)
                    MathNode.VariableNode(BuiltinVar.Y)
                }
                "t" -> {
                    trackNode(depth)
                    MathNode.VariableNode(BuiltinVar.T)
                }
                "theta" -> {
                    trackNode(depth)
                    MathNode.VariableNode(BuiltinVar.THETA)
                }
                else -> {
                    if (lower.length == 1) {
                        val ch = lower[0]
                        if (isPolarMode && ch == 'r') {
                            throw MathParseException("'r' is reserved in polar mode")
                        }
                        if (!GraphSliderRules.isSliderLetterAllowed(ch, isPolarMode)) {
                            throw MathParseException("'$name' is reserved")
                        }
                        trackNode(depth)
                        MathNode.SliderNode(ch)
                    } else {
                        throw MathParseException("Unknown symbol '$name'")
                    }
                }
            }
        }
    }
}
