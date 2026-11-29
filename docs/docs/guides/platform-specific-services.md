# Services without a portable API

Cloudhopper's APIs cover what every target offers in a comparable form:
HTTP, schedules, queues, buckets, tables, configuration and secrets. Many
applications need more: sending email, text messages, payments, a translation
or an AI model. Some of these may get a Cloudhopper API one day; for others,
such as email, the services differ so much between clouds that there may never
be one.

That does not tie your functions to one cloud. Keep the service behind an
interface of your own, implement it once per target, and let the build pick the
implementation and the deployment grant its permissions. The functions stay the
same on every target, and moving to another one means writing one class, not
changing your functions.

This guide shows the pattern with email: Amazon SES on AWS, and SMTP, which
every mail provider offers, on the other targets.

| Step | Where |
|---|---|
| [1. Define the interface](#1-define-the-interface) | your code, used by the functions |
| [2. Implement it per target](#2-implement-it-per-target) | one source folder per target |
| [3. Select the implementation in the build](#3-select-the-implementation-in-the-build) | the target's Maven profile |
| [4. Grant the permissions in the deployment](#4-grant-the-permissions-in-the-deployment) | your own `.tf` file per target |

## 1. Define the interface

The interface describes what your application needs, not what one service
offers: a mail with sender, recipient, reply-to address, subject and text.

```java
package com.example.mail;

import java.util.ServiceLoader;

/** Sends email; implemented once per target. */
public interface Mailer {

    void send(String from, String to, String replyTo, String subject, String text);

    /** The implementation the build put on the classpath (META-INF/services). */
    static Mailer get() {
        return ServiceLoader.load(Mailer.class).findFirst()
                .orElseThrow(() -> new IllegalStateException("No Mailer on the classpath"));
    }
}
```

The function uses only the interface. Everything the deployment has to know
about stays on the function: the configuration it reads and the
[identity](writing-functions.md#identities-and-permissions) that gets the
permission to send.

```java
public class ContactFunction {

    private final Mailer mailer;

    public ContactFunction() {
        this(Mailer.get());
    }

    ContactFunction(Mailer mailer) {   // a fake in unit tests
        this.mailer = mailer;
    }

    @Function(name = "contactForm", identity = "mailer")
    @HttpTrigger(method = "POST", path = "/contact")
    public Map<String, Object> submit(Map<String, Object> form,
                                      @ConfigProperty(name = "mail.sender") String sender,
                                      @ConfigProperty(name = "mail.recipient") String recipient) {
        mailer.send(sender, recipient, String.valueOf(form.get("email")),
                "Contact form", String.valueOf(form.get("message")));
        return Map.of("ok", true);
    }
}
```

Pass configuration to the implementation from the function instead of reading
it in the implementation: the deployment gives a function exactly the
properties and secrets it declares with `@ConfigProperty`, and grants its
identity access to exactly those secrets (see
[Configuration](writing-functions.md#configuration)). An implementation that
reads a property the function does not declare finds no value on AWS and GCP.
The same holds for an SMTP password: declare it on the function, and the
deployment can keep it in the target's secret store.

## 2. Implement it per target

Put each implementation in a source folder of its own, next to `src/main/java`,
named after the target, together with its service registration:

```text
src/main/java/com/example/mail/Mailer.java
src/main/aws-terraform/java/com/example/mail/SesMailer.java
src/main/aws-terraform/resources/META-INF/services/com.example.mail.Mailer
src/main/smtp/java/com/example/mail/SmtpMailer.java
src/main/smtp/resources/META-INF/services/com.example.mail.Mailer
```

Each `META-INF/services/com.example.mail.Mailer` file holds one line, the class
name of the implementation, e.g. `com.example.mail.SesMailer`.

On AWS, SES with the AWS SDK; the client is created once per instance and uses
the region the function runs in:

```java
package com.example.mail;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.*;

public class SesMailer implements Mailer {

    private final SesV2Client ses = SesV2Client.builder()
            .httpClient(UrlConnectionHttpClient.create())
            .build();

    @Override
    public void send(String from, String to, String replyTo, String subject, String text) {
        ses.sendEmail(SendEmailRequest.builder()
                .fromEmailAddress(from)
                .destination(Destination.builder().toAddresses(to).build())
                .replyToAddresses(replyTo)
                .content(EmailContent.builder().simple(Message.builder()
                        .subject(Content.builder().data(subject).build())
                        .body(Body.builder().text(Content.builder().data(text).build()).build())
                        .build()).build())
                .build());
    }
}
```

On the other targets, SMTP with [Jakarta Mail](https://jakartaee.github.io/mail-api/)
(`org.eclipse.angus:angus-mail`). GCP has no email service of its own; Azure
(Azure Communication Services) and Scaleway (Transactional Email) offer SMTP
besides their own APIs, as does every mail provider. Host and credentials are
configuration properties the function declares, for example `mail.smtp.host`,
`mail.smtp.user` and the secret `mail.smtp.password`.

A target-specific implementation is the place for everything that differs: a
service's own API, retries, a provider's rate limits. Keep the interface free
of them.

## 3. Select the implementation in the build

Projects from the [archetype](../modules/maven-archetype.md) build each target
in a Maven profile (`-Paws-terraform`, `-Pgcp-terraform`, ...). Add the source
folder and the service's library in the profile of each target:

```xml
<profile>
    <id>aws-terraform</id>
    <dependencies>
        <!-- ... the dependencies the archetype added ... -->
        <!-- the version from the AWS SDK BOM (software.amazon.awssdk:bom) in dependencyManagement -->
        <dependency>
            <groupId>software.amazon.awssdk</groupId>
            <artifactId>sesv2</artifactId>
            <exclusions>
                <!-- SesMailer uses the URL connection client: a smaller package, a faster start -->
                <exclusion>
                    <groupId>software.amazon.awssdk</groupId>
                    <artifactId>netty-nio-client</artifactId>
                </exclusion>
                <exclusion>
                    <groupId>software.amazon.awssdk</groupId>
                    <artifactId>apache-client</artifactId>
                </exclusion>
            </exclusions>
        </dependency>
        <dependency>
            <groupId>software.amazon.awssdk</groupId>
            <artifactId>url-connection-client</artifactId>
        </dependency>
    </dependencies>
    <build>
        <plugins>
            <plugin>
                <groupId>org.codehaus.mojo</groupId>
                <artifactId>build-helper-maven-plugin</artifactId>
                <version>3.6.0</version>
                <executions>
                    <execution>
                        <id>add-mailer</id>
                        <phase>generate-sources</phase>
                        <goals>
                            <goal>add-source</goal>
                            <goal>add-resource</goal>
                        </goals>
                        <configuration>
                            <sources>
                                <source>src/main/aws-terraform/java</source>
                            </sources>
                            <resources>
                                <resource>
                                    <directory>src/main/aws-terraform/resources</directory>
                                </resource>
                            </resources>
                        </configuration>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
</profile>
```

The other profiles add `src/main/smtp/...` and `angus-mail` the same way. A
profile that already uses the `build-helper-maven-plugin`, such as the Spring
Boot one, gets a second execution.

The package of a target then contains exactly one implementation, and the
libraries of the other targets stay out of it. A missing implementation fails
on the first call with "No Mailer on the classpath"; a test that calls
`Mailer.get()` in each profile finds it in the build.

`ServiceLoader` works in a [native image](../platforms/aws.md#native-image)
without configuration: `native-image` registers the services it finds in
`META-INF/services`. The library itself may need reachability metadata for
reflection or resources; check what it ships, and run the function with an
event of your own in the [native smoke test](../platforms/aws.md#native-image)
to find gaps before a deployment.

If several projects share the implementations, move them into modules of their
own (`mail-aws`, `mail-smtp`) and add the module in the profile instead of the
source folder. Cloudhopper's own runtime modules, such as `provider-aws-publisher`,
work the same way.

## 4. Grant the permissions in the deployment

The generator grants an identity only what the triggers of its functions need.
The service's permissions come from your own `.tf` file per target, next to the
generated ones (see [Customizing targets](customizing-targets.md#add-your-own-configuration)).
This is where the identity on the function pays off: only the role of
`mailer` may send email, not every function of the project.

On AWS, in `src/main/resources/deployment/aws-terraform/mail.tf`:

```hcl
variable "mail_domain" {
  description = "The domain verified in SES that the functions send from"
  type        = string
}

data "aws_caller_identity" "mail" {}
data "aws_region" "mail" {}

resource "aws_iam_role_policy" "mailer_ses" {
  name = "${var.cloudhopper_name_prefix}mailer-ses"
  role = aws_iam_role.identity_mailer.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["ses:SendEmail"]
      Resource = "arn:aws:ses:${data.aws_region.mail.region}:${data.aws_caller_identity.mail.account_id}:identity/${var.mail_domain}"
    }]
  })
}
```

SES checks the permission on the identity of the sender and, if the identity
uses a configuration set by default, on that configuration set as well; add its
ARN to `Resource` then.

With SMTP the function needs no cloud permission, only the credentials: set
`mail.smtp.password` in `cloudhopper_secrets` (on all Terraform targets), and
the deployment grants the function's identity access to that
secret alone. Sender and recipient go into `cloudhopper_config`, for example
`{ "mail.sender" = "noreply@example.com", "mail.recipient" = "team@example.com" }`.

## When to ask for an API

The pattern keeps a gap in Cloudhopper's APIs local to one interface and one
class per target. If you find yourself writing the same interface in several
projects, or a service is offered in a comparable form on all targets, open an
[issue](https://github.com/dukehoff-gmbh/dukehoff-cloudhopper/issues): that is
how the APIs for queues, buckets and tables came about.
