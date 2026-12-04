<?xml version="1.0" encoding="UTF-8"?>
<!--
  Transforms a Camunda 7 process definition to the dialect of spring-bpmn, see Camunda7BpmnPreProcessor.
  Whatever is not matched here is copied unchanged.
-->
<xsl:stylesheet version="1.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
    xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
    xmlns:modeler="http://camunda.org/schema/modeler/1.0"
    xmlns:spring="https://nemeses.de/spring-bpmn"
    exclude-result-prefixes="bpmn camunda modeler">

  <xsl:variable name="identifierCharacters"
      select="'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_'"/>

  <!-- only documents of Camunda 7 are changed -->
  <xsl:template match="/">
    <xsl:choose>
      <xsl:when test="bpmn:definitions/@modeler:executionPlatform = 'Camunda Platform'
          or //camunda:* or //@camunda:*">
        <xsl:apply-templates/>
      </xsl:when>
      <xsl:otherwise>
        <xsl:copy-of select="node()"/>
      </xsl:otherwise>
    </xsl:choose>
  </xsl:template>

  <xsl:template match="@*|node()">
    <xsl:copy>
      <xsl:apply-templates select="@*|node()"/>
    </xsl:copy>
  </xsl:template>

  <!-- the key of a process is its id, but the engine prefers the name -->
  <xsl:template match="bpmn:process/@name"/>

  <xsl:template match="bpmn:serviceTask[@camunda:delegateExpression and not(@spring:bean)]">
    <xsl:variable name="bean">
      <xsl:call-template name="identifier">
        <xsl:with-param name="expression" select="@camunda:delegateExpression"/>
      </xsl:call-template>
    </xsl:variable>
    <xsl:copy>
      <xsl:apply-templates select="@*"/>
      <xsl:if test="$bean != ''">
        <xsl:attribute name="spring:bean">
          <xsl:value-of select="$bean"/>
        </xsl:attribute>
      </xsl:if>
      <xsl:apply-templates select="node()"/>
    </xsl:copy>
  </xsl:template>

  <!-- Camunda passes only mapped variables, the engine passes all variables if there is no mapping at all -->
  <xsl:template match="bpmn:callActivity[not(bpmn:extensionElements/spring:in or bpmn:extensionElements/spring:out)]">
    <xsl:variable name="in" select="bpmn:extensionElements/camunda:in[not(@businessKey)]"/>
    <xsl:variable name="out" select="bpmn:extensionElements/camunda:out"/>
    <xsl:copy>
      <xsl:apply-templates select="@*|bpmn:documentation"/>
      <xsl:element name="extensionElements" namespace="http://www.omg.org/spec/BPMN/20100524/MODEL">
        <xsl:apply-templates select="bpmn:extensionElements/node()[not(self::camunda:in or self::camunda:out)]"/>
        <xsl:choose>
          <xsl:when test="not($in or $out)">
            <!-- the mapping of a variable that does not exist passes nothing, in both directions -->
            <spring:in source="camunda:none" target="camunda:none"/>
          </xsl:when>
          <xsl:when test="count($in) = 1 and $in/@variables = 'all' and count($out) = 1 and $out/@variables = 'all'"/>
          <xsl:otherwise>
            <!-- a mapping without source and target is copied, too, so that the engine rejects it -->
            <xsl:for-each select="$in">
              <spring:in>
                <xsl:copy-of select="@*"/>
              </spring:in>
            </xsl:for-each>
            <xsl:for-each select="$out">
              <spring:out>
                <xsl:copy-of select="@*"/>
              </spring:out>
            </xsl:for-each>
          </xsl:otherwise>
        </xsl:choose>
      </xsl:element>
      <xsl:apply-templates select="node()[not(self::bpmn:documentation or self::bpmn:extensionElements)]"/>
    </xsl:copy>
  </xsl:template>

  <xsl:template match="bpmn:multiInstanceLoopCharacteristics[@camunda:collection and not(bpmn:loopDataInputRef)]">
    <xsl:variable name="collection">
      <xsl:call-template name="identifier">
        <xsl:with-param name="expression" select="@camunda:collection"/>
      </xsl:call-template>
    </xsl:variable>
    <xsl:copy>
      <xsl:apply-templates select="@*|bpmn:documentation|bpmn:extensionElements|bpmn:loopCardinality"/>
      <xsl:if test="$collection != ''">
        <xsl:element name="loopDataInputRef" namespace="http://www.omg.org/spec/BPMN/20100524/MODEL">
          <xsl:value-of select="$collection"/>
        </xsl:element>
      </xsl:if>
      <xsl:apply-templates select="bpmn:loopDataOutputRef|bpmn:inputDataItem"/>
      <xsl:if test="$collection != '' and @camunda:elementVariable and not(bpmn:inputDataItem)">
        <xsl:element name="inputDataItem" namespace="http://www.omg.org/spec/BPMN/20100524/MODEL">
          <xsl:attribute name="name">
            <xsl:value-of select="@camunda:elementVariable"/>
          </xsl:attribute>
        </xsl:element>
      </xsl:if>
      <xsl:apply-templates select="bpmn:outputDataItem|bpmn:complexBehaviorDefinition|bpmn:completionCondition"/>
    </xsl:copy>
  </xsl:template>

  <xsl:template match="bpmn:conditionExpression/text()|bpmn:loopCardinality/text()|bpmn:loopCondition/text()">
    <xsl:call-template name="expression">
      <xsl:with-param name="text" select="."/>
    </xsl:call-template>
  </xsl:template>

  <!-- the numbers become doubles, because a division yields a double in JUEL but an integer in SpEL -->
  <xsl:template match="bpmn:completionCondition/text()">
    <xsl:variable name="active">
      <xsl:call-template name="replace">
        <xsl:with-param name="text" select="."/>
        <xsl:with-param name="from" select="'nrOfActiveInstances'"/>
        <xsl:with-param name="to" select="'(1.0 * numberOfActiveInstances)'"/>
      </xsl:call-template>
    </xsl:variable>
    <xsl:variable name="completed">
      <xsl:call-template name="replace">
        <xsl:with-param name="text" select="$active"/>
        <xsl:with-param name="from" select="'nrOfCompletedInstances'"/>
        <xsl:with-param name="to" select="'(1.0 * numberOfCompletedInstances)'"/>
      </xsl:call-template>
    </xsl:variable>
    <xsl:variable name="all">
      <xsl:call-template name="replace">
        <xsl:with-param name="text" select="$completed"/>
        <xsl:with-param name="from" select="'nrOfInstances'"/>
        <xsl:with-param name="to" select="'(1.0 * numberOfInstances)'"/>
      </xsl:call-template>
    </xsl:variable>
    <xsl:call-template name="expression">
      <xsl:with-param name="text" select="$all"/>
    </xsl:call-template>
  </xsl:template>

  <!-- #{...} becomes ${...}, the only delimiters the engine knows -->
  <xsl:template name="expression">
    <xsl:param name="text"/>
    <xsl:choose>
      <xsl:when test="starts-with(normalize-space($text), '#{')">
        <xsl:value-of select="concat('${', substring-after($text, '#{'))"/>
      </xsl:when>
      <xsl:otherwise>
        <xsl:value-of select="$text"/>
      </xsl:otherwise>
    </xsl:choose>
  </xsl:template>

  <!-- the name in "name", "${name}" or "#{name}"; empty for any other expression -->
  <xsl:template name="identifier">
    <xsl:param name="expression"/>
    <xsl:variable name="text" select="normalize-space($expression)"/>
    <xsl:variable name="name">
      <xsl:choose>
        <xsl:when test="starts-with($text, '${') or starts-with($text, '#{')">
          <xsl:value-of select="normalize-space(substring-before(substring-after($text, '{'), '}'))"/>
        </xsl:when>
        <xsl:otherwise>
          <xsl:value-of select="$text"/>
        </xsl:otherwise>
      </xsl:choose>
    </xsl:variable>
    <xsl:if test="translate($name, $identifierCharacters, '') = '' and substring-after($text, '}') = ''">
      <xsl:value-of select="$name"/>
    </xsl:if>
  </xsl:template>

  <xsl:template name="replace">
    <xsl:param name="text"/>
    <xsl:param name="from"/>
    <xsl:param name="to"/>
    <xsl:choose>
      <xsl:when test="contains($text, $from)">
        <xsl:value-of select="concat(substring-before($text, $from), $to)"/>
        <xsl:call-template name="replace">
          <xsl:with-param name="text" select="substring-after($text, $from)"/>
          <xsl:with-param name="from" select="$from"/>
          <xsl:with-param name="to" select="$to"/>
        </xsl:call-template>
      </xsl:when>
      <xsl:otherwise>
        <xsl:value-of select="$text"/>
      </xsl:otherwise>
    </xsl:choose>
  </xsl:template>
</xsl:stylesheet>
