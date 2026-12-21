package cn.axuu.sharding.aop;

import cn.axuu.sharding.annotation.ShardingHint;
import cn.axuu.sharding.support.ShardTarget;
import cn.axuu.sharding.support.ShardingRouter;
import org.apache.shardingsphere.infra.hint.HintManager;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;

/**
 * {@link ShardingHint} 声明式 Hint 强制路由切面。
 * <p>
 * 通过 {@code try (HintManager hintManager = HintManager.getInstance())} 强制绑定与回收线程上下文，
 * 杜绝手动使用 {@code HintManager} 漏掉 {@code close()} 引发的线程复用路由串库事故。
 */
@Aspect
public class ShardingHintAspect {

    private final ShardingRouter router;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer nameDiscoverer = new DefaultParameterNameDiscoverer();

    public ShardingHintAspect(ShardingRouter router) {
        this.router = router;
    }

    @Around("@annotation(shardingHint)")
    public Object around(ProceedingJoinPoint pjp, ShardingHint shardingHint) throws Throwable {
        EvaluationContext context = buildEvaluationContext(pjp);
        String table = shardingHint.table();

        HintManager.clear();
        try (HintManager hintManager = HintManager.getInstance()) {
            if (StringUtils.hasText(shardingHint.slot())) {
                Object slotObj = evaluate(shardingHint.slot(), context);
                if (slotObj == null) {
                    throw new IllegalArgumentException("@ShardingHint slot 表达式解析为空: " + shardingHint.slot());
                }
                int slot = slotObj instanceof Number
                        ? ((Number) slotObj).intValue()
                        : Integer.parseInt(slotObj.toString().trim());
                ShardTarget target = router.shardBySlot(table, slot);
                if (shardingHint.databaseOnly()) {
                    hintManager.setDataSourceName(target.dbName());
                } else {
                    hintManager.addDatabaseShardingValue(table, target.dbName());
                    hintManager.addTableShardingValue(table, target.tableName());
                }
            } else {
                Comparable<?> dbVal = toComparable(evaluate(shardingHint.dbValue(), context));
                Comparable<?> tableVal = toComparable(evaluate(shardingHint.tableValue(), context));
                if (shardingHint.databaseOnly()) {
                    if (dbVal == null) {
                        throw new IllegalArgumentException("@ShardingHint(databaseOnly=true) 必须提供 dbValue 或 slot");
                    }
                    hintManager.setDataSourceName(String.valueOf(dbVal));
                } else {
                    if (dbVal != null) {
                        hintManager.addDatabaseShardingValue(table, dbVal);
                    }
                    if (tableVal != null) {
                        hintManager.addTableShardingValue(table, tableVal);
                    }
                }
            }
            return pjp.proceed();
        }
    }

    private EvaluationContext buildEvaluationContext(ProceedingJoinPoint pjp) {
        StandardEvaluationContext context = new StandardEvaluationContext();
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        Method method = signature.getMethod();
        Object[] args = pjp.getArgs();
        String[] paramNames = nameDiscoverer.getParameterNames(method);
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length && i < args.length; i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }
        for (int i = 0; i < args.length; i++) {
            context.setVariable("p" + i, args[i]);
            context.setVariable("a" + i, args[i]);
        }
        return context;
    }

    private Object evaluate(String spel, EvaluationContext context) {
        if (!StringUtils.hasText(spel)) {
            return null;
        }
        return parser.parseExpression(spel).getValue(context);
    }

    private Comparable<?> toComparable(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Comparable<?>) {
            return (Comparable<?>) value;
        }
        return String.valueOf(value);
    }
}
