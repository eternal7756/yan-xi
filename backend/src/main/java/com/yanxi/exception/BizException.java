package com.yanxi.exception;

/**
 * 业务异常：用于 Service 层主动抛出、需要把提示语原样返回给前端的场景，
 * 例如「手机号格式错误」「座位已抢完」「一人限购一张」。
 * <p>
 * 和系统异常（RuntimeException）的语义区别在于：
 * 业务异常是用户操作不符合预期，属于正常流程，不需要打堆栈、不需要告警；
 * 系统异常是程序 bug 或依赖故障，必须记录完整堆栈便于排查。
 *
 * @author 李石
 */
public class BizException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public BizException(String message) {
        super(message);
    }

    public BizException(String message, Throwable cause) {
        super(message, cause);
    }
}
